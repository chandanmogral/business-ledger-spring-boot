import { NextResponse } from "next/server";
import {
  NO_STORE_HEADERS,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { isUuid, springApprovalsCall } from "@/lib/server/bff-approvals";

type Params = { params: Promise<{ ledgerId: string; entryId: string }> };

/** The approval thread behind a posted entry; `submission` is null when it was posted directly. */
export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { ledgerId, entryId } = await params;
  if (!isUuid(entryId)) {
    return NextResponse.json({ error: "Not found" }, { status: 404, headers: NO_STORE_HEADERS });
  }
  const ledger = await springFinancialGet<{ businessId: string }>(auth.accessToken, organizationPath(auth.scope, `/ledgers/${ledgerId}`));
  if (ledger instanceof Response) {
    return ledger;
  }
  if (!ledgerAllowedInBusinessScope(ledger.businessId, auth.scope)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return springApprovalsCall(
    auth.accessToken,
    "GET",
    organizationPath(auth.scope, `/ledgers/${ledgerId}/entries/${entryId}/approval`),
  );
}
