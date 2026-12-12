import { jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import { requireBffFinancialWrite } from "@/lib/server/bff-financial-write";
import { isUuid, sanitizeDecisionBody, sanitizeResubmitBody, springApprovalsCall } from "@/lib/server/bff-approvals";
import { readJsonBody } from "@/lib/server/http/bff-route";

type Params = { params: Promise<{ submissionId: string; action: string }> };

const ACTIONS = new Set(["approve", "reject", "withdraw", "request-changes", "review", "resubmit"]);

/**
 * Act on one held entry: approve, reject, send back with a comment (request-changes), mark reviewed, withdraw, or
 * resend corrected details (resubmit). CSRF-protected; Spring decides who may do what.
 */
export async function POST(request: Request, { params }: Params) {
  const { submissionId, action } = await params;
  if (!isUuid(submissionId) || !ACTIONS.has(action)) {
    return jsonNoStore({ error: "Not found" }, 404);
  }
  const auth = await requireBffFinancialWrite(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  let raw: unknown = null;
  try {
    raw = await readJsonBody(request);
  } catch {
    raw = null;
  }
  const body = action === "resubmit" ? sanitizeResubmitBody(raw) : sanitizeDecisionBody(raw);
  if (!body) {
    return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
  }
  return springApprovalsCall(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, `/approvals/submissions/${submissionId}/${action}`),
    action === "withdraw" ? undefined : body,
  );
}
