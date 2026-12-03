import {
  appendBusinessScope,
  jsonNoStore,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { normalizeOverview } from "@/lib/financial/normalize-spring";

export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const queryParams = appendBusinessScope(new URLSearchParams(), auth.scope.businessIds);
  const query = queryParams.size ? `?${queryParams.toString()}` : "";
  const payload = await springFinancialGet<{
    totalBalancePaise: number;
    ledgers: Array<{ ledgerId: string; displayName: string; businessId: string; balancePaise: number }>;
  }>(auth.accessToken, organizationPath(auth.scope, `/reports/overview${query}`));
  if (payload instanceof Response) {
    return payload;
  }
  return jsonNoStore(normalizeOverview(payload));
}