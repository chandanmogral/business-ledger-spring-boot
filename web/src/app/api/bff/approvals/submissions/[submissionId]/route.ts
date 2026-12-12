import { jsonNoStore, organizationPath, requireBffFinancialAuth } from "@/lib/server/bff-financial";
import { isUuid, springApprovalsCall } from "@/lib/server/bff-approvals";

type Params = { params: Promise<{ submissionId: string }> };

export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { submissionId } = await params;
  if (!isUuid(submissionId)) {
    return jsonNoStore({ error: "Not found" }, 404);
  }
  return springApprovalsCall(auth.accessToken, "GET", organizationPath(auth.scope, `/approvals/submissions/${submissionId}`));
}
