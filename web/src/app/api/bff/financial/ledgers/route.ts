import {
  jsonNoStore,
  ledgerAllowedInBusinessScope,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { normalizeLedgerSummary } from "@/lib/financial/normalize-spring";

export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const rows = await springFinancialGet<
    Array<{
      id: string;
      displayName: string;
      businessLabel: string;
      businessId: string;
      direction: "RECEIVABLE" | "PAYABLE";
      balancePaise: number;
      offsetAccountsUsePrimary?: boolean;
    }>
  >(auth.accessToken, organizationPath(auth.scope, "/ledgers"));
  if (rows instanceof Response) {
    return rows;
  }
  const filtered = rows.filter((row) => ledgerAllowedInBusinessScope(row.businessId, auth.scope));
  return jsonNoStore(filtered.map(normalizeLedgerSummary));
}