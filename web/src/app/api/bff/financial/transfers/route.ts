import { jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import {
  ensureLedgerInWriteScope,
  readWriteJsonBody,
  executeSpringFinancialWrite,
  requireBffFinancialWrite,
} from "@/lib/server/bff-financial-write";
import { normalizeTransfer } from "@/lib/financial/normalize-spring";

type TransferBody = {
  sourceLedgerId?: string;
  destinationLedgerId?: string;
  amountPaise?: string;
  entryDate?: string;
  description?: string;
  reference?: string | null;
};

export async function POST(request: Request) {
  const auth = await requireBffFinancialWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const payload = body as TransferBody;
  if (
    !payload.sourceLedgerId ||
    !payload.destinationLedgerId ||
    payload.sourceLedgerId === payload.destinationLedgerId ||
    !payload.amountPaise ||
    !payload.entryDate ||
    !payload.description?.trim()
  ) {
    return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
  }
  const source = await ensureLedgerInWriteScope(auth, payload.sourceLedgerId);
  if (source instanceof Response) {
    return source;
  }
  const dest = await ensureLedgerInWriteScope(auth, payload.destinationLedgerId);
  if (dest instanceof Response) {
    return dest;
  }
  const springBody = {
    sourceLedgerId: payload.sourceLedgerId,
    destinationLedgerId: payload.destinationLedgerId,
    amountPaise: String(payload.amountPaise),
    entryDate: payload.entryDate,
    description: payload.description.trim(),
    reference: payload.reference?.trim() || null,
  };
  const result = await executeSpringFinancialWrite({
    auth,
    springPath: organizationPath(auth.scope, "/ledgers/transfers"),
    springBody,
    bffPath: "/api/bff/financial/transfers",
    kind: "transfer",
  });
  if (result instanceof Response) {
    return result;
  }
  return jsonNoStore(normalizeTransfer(result as Parameters<typeof normalizeTransfer>[0]));
}