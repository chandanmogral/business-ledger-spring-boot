import { jsonNoStore, organizationPath, requireBffFinancialAuth, springFinancialGet } from "@/lib/server/bff-financial";

export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const payload = await springFinancialGet<{
    organizationTimezone: string;
    entryDateFieldMeaning: string;
  }>(auth.accessToken, organizationPath(auth.scope, "/reports/date-semantics"));
  if (payload instanceof Response) {
    return payload;
  }
  return jsonNoStore(payload);
}