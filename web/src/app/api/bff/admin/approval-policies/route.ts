import { NextResponse } from "next/server";
import { hasOrgAdminCapabilities, requireBffAdminAuth } from "@/lib/server/bff-admin";
import { NO_STORE_HEADERS, organizationPath } from "@/lib/server/bff-financial";
import { springApprovalsCall } from "@/lib/server/bff-approvals";

/** Per-business approval rules for the Settings page. Organization admins only. */
export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return springApprovalsCall(auth.accessToken, "GET", organizationPath(auth.scope, "/settings/approval-policies"));
}
