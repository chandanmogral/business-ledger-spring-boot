import { NextResponse } from "next/server";
import {
  jsonNoStore,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
  NO_STORE_HEADERS,
} from "@/lib/server/bff-financial";
import { normalizeActivity } from "@/lib/financial/normalize-spring";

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
  const fromDate = url.searchParams.get("fromDate");
  const toDate = url.searchParams.get("toDate");
  if (!fromDate || !toDate) {
    return NextResponse.json({ error: "fromDate and toDate are required" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  const entryEvent = url.searchParams.get("entryEvent");
  const query = new URLSearchParams({ fromDate, toDate });
  if (entryEvent) {
    query.set("entryEvent", entryEvent);
  }
  const payload = await springFinancialGet<{
    fromDate: string;
    toDate: string;
    netPrimaryPaiseMovement: number;
    entryCount: number;
  }>(auth.accessToken, organizationPath(auth.scope, `/reports/ledgers/${ledgerId}/activity?${query.toString()}`));
  if (payload instanceof Response) {
    return payload;
  }
  return jsonNoStore(normalizeActivity(payload));
}