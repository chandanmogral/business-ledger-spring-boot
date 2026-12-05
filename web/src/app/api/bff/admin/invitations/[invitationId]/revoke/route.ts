import {
  hasInvitationAdminCapabilities,
  jsonNoStore,
  organizationPath,
  requireBffAdminWrite,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

type Params = { params: Promise<{ invitationId: string }> };

export async function POST(request: Request, { params }: Params) {
  const { invitationId } = await params;
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasInvitationAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const result = await springAdminJson(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, `/invitations/${invitationId}/revoke`),
    {},
  );
  if (result instanceof Response) {
    return result;
  }
  return jsonNoStore(result);
}