import {
  jsonNoStore,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { normalizeEntryDetail } from "@/lib/financial/normalize-spring";
import { NextResponse } from "next/server";
import { NO_STORE_HEADERS } from "@/lib/server/bff-financial";

type Params = { params: Promise<{ ledgerId: string; entryId: string }> };

export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId, entryId } = await params;
  const ledger = await springFinancialGet<{ businessId: string }>(
    auth.accessToken,
    organizationPath(auth.scope, `/ledgers/${ledgerId}`),
  );
  if (ledger instanceof Response) {
    return ledger;
  }
  if (!ledgerAllowedInBusinessScope(ledger.businessId, auth.scope)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  const entry = await springFinancialGet<Parameters<typeof normalizeEntryDetail>[0]>(
    auth.accessToken,
    organizationPath(auth.scope, `/ledgers/${ledgerId}/entries/${entryId}`),
  );
  if (entry instanceof Response) {
    return entry;
  }
  return jsonNoStore(normalizeEntryDetail(entry));
}