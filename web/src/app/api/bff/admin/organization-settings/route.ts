import { NextResponse } from "next/server";
import {
  ACCOUNT_NO_STORE,
  invalidRequest,
  sanitizeOrganizationConfigurationBody,
  springAccountCall,
} from "@/lib/server/bff-account";
import { hasOrgAdminCapabilities, requireBffAdminAuth, requireBffAdminWrite } from "@/lib/server/bff-admin";
import { readJsonBody } from "@/lib/server/http/bff-route";

function forbidden() {
  return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: ACCOUNT_NO_STORE });
}

/** Organization configuration for the scoped organization (?org=). Organization admins only. */
export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return forbidden();
  }
  return springAccountCall(auth.accessToken, "GET", `/api/v1/organizations/${auth.scope.organizationId}/settings/configuration`);
}

export async function PATCH(request: Request) {
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return forbidden();
  }
  let body: Record<string, unknown> | null;
  try {
    body = sanitizeOrganizationConfigurationBody(await readJsonBody(request));
  } catch {
    return invalidRequest();
  }
  if (!body) {
    return invalidRequest();
  }
  return springAccountCall(
    auth.accessToken,
    "PATCH",
    `/api/v1/organizations/${auth.scope.organizationId}/settings/configuration`,
    body,
  );
}
