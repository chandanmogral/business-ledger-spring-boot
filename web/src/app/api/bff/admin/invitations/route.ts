import { readWriteJsonBody } from "@/lib/server/bff-financial-write";
import {
  hasInvitationAdminCapabilities,
  jsonNoStore,
  organizationPath,
  requireBffAdminAuth,
  requireBffAdminWrite,
  springAdminGet,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasInvitationAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const rows = await springAdminGet(auth.accessToken, organizationPath(auth.scope, "/invitations"));
  if (rows instanceof Response) {
    return rows;
  }
  return jsonNoStore(rows);
}

export async function POST(request: Request) {
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasInvitationAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const created = await springAdminJson(auth.accessToken, "POST", organizationPath(auth.scope, "/invitations"), body);
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}