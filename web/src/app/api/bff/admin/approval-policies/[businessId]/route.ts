import { NextResponse } from "next/server";
import { hasOrgAdminCapabilities, requireBffAdminWrite } from "@/lib/server/bff-admin";
import { NO_STORE_HEADERS, jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import { isUuid, sanitizeBusinessPolicyBody, springApprovalsCall } from "@/lib/server/bff-approvals";
import { readJsonBody } from "@/lib/server/http/bff-route";

type Params = { params: Promise<{ businessId: string }> };

function forbidden() {
  return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
}

/** Sets one business's own approval rule. Organization admins only. */
export async function PUT(request: Request, { params }: Params) {
  const { businessId } = await params;
  if (!isUuid(businessId)) {
    return jsonNoStore({ error: "Not found" }, 404);
  }
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return forbidden();
  }
  let raw: unknown;
  try {
    raw = await readJsonBody(request);
  } catch {
    return jsonNoStore({ error: "Validation failed" }, 400);
  }
  const body = sanitizeBusinessPolicyBody(raw);
  if (!body) {
    return jsonNoStore({ error: "Validation failed" }, 400);
  }
  return springApprovalsCall(
    auth.accessToken,
    "PUT",
    organizationPath(auth.scope, `/settings/approval-policies/${businessId}`),
    body,
  );
}

/** Returns the business to the organization default rule. */
export async function DELETE(request: Request, { params }: Params) {
  const { businessId } = await params;
  if (!isUuid(businessId)) {
    return jsonNoStore({ error: "Not found" }, 404);
  }
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return forbidden();
  }
  return springApprovalsCall(auth.accessToken, "DELETE", organizationPath(auth.scope, `/settings/approval-policies/${businessId}`));
}
