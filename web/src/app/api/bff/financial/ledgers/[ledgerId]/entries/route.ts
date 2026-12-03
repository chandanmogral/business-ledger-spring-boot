import {
  jsonNoStore,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { normalizeHistory } from "@/lib/financial/normalize-spring";
import { NextResponse } from "next/server";
import { NO_STORE_HEADERS } from "@/lib/server/bff-financial";

type Params = { params: Promise<{ ledgerId: string }> };

export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId } = await params;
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
  const url = new URL(request.url);
  const query = new URLSearchParams();
  for (const key of ["fromDate", "toDate", "entryEvent", "page", "size"]) {
    const value = url.searchParams.get(key);
    if (value) {
      query.set(key, value);
    }
  }
  const suffix = query.size ? `?${query.toString()}` : "";
  const history = await springFinancialGet<{
    page: number;
    size: number;
    entries: Array<{
      id: string;
      entryDate: string;
      description: string;
      reference: string | null;
      entryEvent: string;
      amountPaise: number | null;
    }>;
  }>(auth.accessToken, organizationPath(auth.scope, `/ledgers/${ledgerId}/entries${suffix}`));
  if (history instanceof Response) {
    return history;
  }
  return jsonNoStore(normalizeHistory(history));
}