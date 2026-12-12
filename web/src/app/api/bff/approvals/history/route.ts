import { organizationPath, requireBffFinancialAuth } from "@/lib/server/bff-financial";
import { isUuid, springApprovalsCall } from "@/lib/server/bff-approvals";
import { filterSubmissionsToScope } from "@/lib/approvals/scope";
import { jsonNoStore } from "@/lib/server/bff-financial";

const DATE = /^\d{4}-\d{2}-\d{2}$/;
const STATUSES = new Set(["APPROVED", "REJECTED", "WITHDRAWN"]);

/** Decided entries. Spring limits business admins to their own businesses; the shell scope narrows further. */
export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const url = new URL(request.url);
  const query = new URLSearchParams();
  const status = url.searchParams.get("status");
  const businessId = url.searchParams.get("businessId");
  const fromDate = url.searchParams.get("fromDate");
  const toDate = url.searchParams.get("toDate");
  const page = url.searchParams.get("page");
  const size = url.searchParams.get("size");
  if ((status && !STATUSES.has(status)) || (businessId && !isUuid(businessId))) {
    return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
  }
  if ((fromDate && !DATE.test(fromDate)) || (toDate && !DATE.test(toDate))) {
    return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
  }
  if (status) query.set("status", status);
  if (businessId) query.set("businessId", businessId);
  if (fromDate) query.set("fromDate", fromDate);
  if (toDate) query.set("toDate", toDate);
  if (page && /^\d{1,5}$/.test(page)) query.set("page", page);
  if (size && /^\d{1,3}$/.test(size)) query.set("size", size);
  const suffix = query.size ? `?${query.toString()}` : "";
  const response = await springApprovalsCall(auth.accessToken, "GET", organizationPath(auth.scope, `/approvals/history${suffix}`));
  return filterSubmissionsToScope(response, auth.scope.businessIds);
}
