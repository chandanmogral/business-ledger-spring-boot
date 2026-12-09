import {
  jsonNoStore,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { normalizeLedgerSummary } from "@/lib/financial/normalize-spring";
import { NextResponse } from "next/server";
import { NO_STORE_HEADERS } from "@/lib/server/bff-financial";

type Params = { params: Promise<{ ledgerId: string }> };

export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId } = await params;
  const payload = await springFinancialGet<{
    id: string;
    displayName: string;
    businessLabel: string;
    businessId: string;
    direction: "RECEIVABLE" | "PAYABLE";
    balancePaise: number;
    offsetAccountsUsePrimary?: boolean;
  }>(auth.accessToken, organizationPath(auth.scope, `/ledgers/${ledgerId}`));
  if (payload instanceof Response) {
    return payload;
  }
  if (!ledgerAllowedInBusinessScope(payload.businessId, auth.scope)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return jsonNoStore(normalizeLedgerSummary(payload));
}