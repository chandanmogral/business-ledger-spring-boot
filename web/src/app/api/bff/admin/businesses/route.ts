import { readWriteJsonBody } from "@/lib/server/bff-financial-write";
import {
  hasOrgAdminCapabilities,
  jsonNoStore,
  organizationPath,
  requireBffAdminWrite,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

export async function POST(request: Request) {
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const created = await springAdminJson(auth.accessToken, "POST", organizationPath(auth.scope, "/businesses"), body);
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}