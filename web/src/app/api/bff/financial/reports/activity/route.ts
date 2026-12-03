import { NextResponse } from "next/server";
import {
  appendBusinessScope,
  jsonNoStore,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
  NO_STORE_HEADERS,
} from "@/lib/server/bff-financial";
import { normalizeActivity } from "@/lib/financial/normalize-spring";

export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const org = auth.accessContext.organizations.find((item) => item.organizationId === auth.scope.organizationId);
  if (!org || org.orgRole !== "ORG_ADMIN") {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  const url = new URL(request.url);
  const fromDate = url.searchParams.get("fromDate");
  const toDate = url.searchParams.get("toDate");
  if (!fromDate || !toDate) {
    return NextResponse.json({ error: "fromDate and toDate are required" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  const query = appendBusinessScope(
    new URLSearchParams({ fromDate, toDate }),
    auth.scope.businessIds,
  );
  const payload = await springFinancialGet<{
    fromDate: string;
    toDate: string;
    netPrimaryPaiseMovement: string | number;
    entryCount: number;
  }>(auth.accessToken, organizationPath(auth.scope, `/reports/activity?${query.toString()}`));
  if (payload instanceof Response) {
    return payload;
  }
  return jsonNoStore(normalizeActivity(payload));
}