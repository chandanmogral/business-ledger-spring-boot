import { jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import {
  ensureLedgerInWriteScope,
  readWriteJsonBody,
  executeSpringFinancialWrite,
  requireBffFinancialWrite,
} from "@/lib/server/bff-financial-write";
import { normalizeEntryDetail } from "@/lib/financial/normalize-spring";
import { isPendingApprovalResult } from "@/lib/approvals/types";

type Params = { params: Promise<{ ledgerId: string }> };

type EventBody = {
  eventType?: string;
  amountPaise?: string;
  entryDate?: string;
  description?: string;
  reference?: string | null;
};

export async function POST(request: Request, { params }: Params) {
  const auth = await requireBffFinancialWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId } = await params;
  const scopeCheck = await ensureLedgerInWriteScope(auth, ledgerId);
  if (scopeCheck instanceof Response) {
    return scopeCheck;
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const payload = body as EventBody;
  if (!payload.eventType || !payload.amountPaise || !payload.entryDate || !payload.description?.trim()) {
    return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
  }
  const springBody = {
    eventType: payload.eventType,
    amountPaise: String(payload.amountPaise),
    entryDate: payload.entryDate,
    description: payload.description.trim(),
    reference: payload.reference?.trim() || null,
  };
  const bffPath = `/api/bff/financial/ledgers/${ledgerId}/events`;
  const result = await executeSpringFinancialWrite({
    auth,
    springPath: organizationPath(auth.scope, `/ledgers/${ledgerId}/events`),
    springBody,
    bffPath,
    kind: "event",
  });
  if (result instanceof Response) {
    return result;
  }
  if (isPendingApprovalResult(result)) {
    // Held for approval (ADR-0004): nothing is in the ledger yet.
    return jsonNoStore(result, 202);
  }
  return jsonNoStore(normalizeEntryDetail(result as Parameters<typeof normalizeEntryDetail>[0]));
}