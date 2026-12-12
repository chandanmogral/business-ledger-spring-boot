import { NextResponse } from "next/server";
import {
  NO_STORE_HEADERS,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { springApprovalsCall } from "@/lib/server/bff-approvals";

type Params = { params: Promise<{ ledgerId: string }> };

/** Waiting and recently rejected entries on one ledger (not yet in its transactions). */
export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId } = await params;
  const ledger = await springFinancialGet<{ businessId: string }>(auth.accessToken, organizationPath(auth.scope, `/ledgers/${ledgerId}`));
  if (ledger instanceof Response) {
    return ledger;
  }
  if (!ledgerAllowedInBusinessScope(ledger.businessId, auth.scope)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return springApprovalsCall(auth.accessToken, "GET", organizationPath(auth.scope, `/ledgers/${ledgerId}/submissions`));
}
