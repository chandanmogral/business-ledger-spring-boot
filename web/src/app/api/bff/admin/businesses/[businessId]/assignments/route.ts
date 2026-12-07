import { readWriteJsonBody } from "@/lib/server/bff-financial-write";
import {
  businessInCallerScope,
  jsonNoStore,
  organizationPath,
  requireBffAdminAuth,
  requireBffAdminWrite,
  springAdminGet,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

type Params = { params: Promise<{ businessId: string }> };

export async function GET(request: Request, { params }: Params) {
  const { businessId } = await params;
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const rows = await springAdminGet(
    auth.accessToken,
    organizationPath(auth.scope, `/businesses/${businessId}/assignments`),
  );
  if (rows instanceof Response) {
    return rows;
  }
  return jsonNoStore(rows);
}

export async function POST(request: Request, { params }: Params) {
  const { businessId } = await params;
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!businessInCallerScope(auth, businessId)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: { "Cache-Control": "no-store" } });
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const created = await springAdminJson(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, `/businesses/${businessId}/assignments`),
    body,
  );
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}