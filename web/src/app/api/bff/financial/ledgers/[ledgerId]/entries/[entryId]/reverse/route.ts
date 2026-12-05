import { jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import {
  ensureLedgerInWriteScope,
  readWriteJsonBody,
  executeSpringFinancialWrite,
  requireBffFinancialWrite,
} from "@/lib/server/bff-financial-write";
import { normalizeEntryDetail } from "@/lib/financial/normalize-spring";

type Params = { params: Promise<{ ledgerId: string; entryId: string }> };

type ReverseBody = {
  description?: string;
  reference?: string | null;
  reason?: string;
};

export async function POST(request: Request, { params }: Params) {
  const auth = await requireBffFinancialWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId, entryId } = await params;
  const scopeCheck = await ensureLedgerInWriteScope(auth, ledgerId);
  if (scopeCheck instanceof Response) {
    return scopeCheck;
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const payload = body as ReverseBody;
  if (!payload.description?.trim() || !payload.reason?.trim()) {
    return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
  }
  const springBody = {
    description: payload.description.trim(),
    reference: payload.reference?.trim() || null,
    reason: payload.reason.trim(),
  };
  const bffPath = `/api/bff/financial/ledgers/${ledgerId}/entries/${entryId}/reverse`;
  const result = await executeSpringFinancialWrite({
    auth,
    springPath: organizationPath(auth.scope, `/ledgers/${ledgerId}/entries/${entryId}/reverse`),
    springBody,
    bffPath,
    kind: "reversal",
  });
  if (result instanceof Response) {
    return result;
  }
  return jsonNoStore(normalizeEntryDetail(result as Parameters<typeof normalizeEntryDetail>[0]));
}