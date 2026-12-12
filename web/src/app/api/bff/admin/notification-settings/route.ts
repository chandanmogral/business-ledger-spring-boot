import { NextResponse } from "next/server";
import {
  ACCOUNT_NO_STORE,
  invalidRequest,
  sanitizeNotificationSettingsBody,
  springAccountCall,
} from "@/lib/server/bff-account";
import { hasOrgAdminCapabilities, requireBffAdminAuth, requireBffAdminWrite } from "@/lib/server/bff-admin";
import { readJsonBody } from "@/lib/server/http/bff-route";

function forbidden() {
  return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: ACCOUNT_NO_STORE });
}

/** Notification switches for the scoped organization (?org=), ADR-0005. Organization admins only. */
export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return forbidden();
  }
  return springAccountCall(auth.accessToken, "GET", `/api/v1/organizations/${auth.scope.organizationId}/settings/notifications`);
}

export async function PATCH(request: Request) {
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return forbidden();
  }
  let body: ReturnType<typeof sanitizeNotificationSettingsBody>;
  try {
    body = sanitizeNotificationSettingsBody(await readJsonBody(request));
  } catch {
    return invalidRequest();
  }
  if (!body) {
    return invalidRequest();
  }
  return springAccountCall(
    auth.accessToken,
    "PATCH",
    `/api/v1/organizations/${auth.scope.organizationId}/settings/notifications`,
    body,
  );
}
