import { parseCreateGlAccountBody } from "@/lib/admin/gl-account";
import {
  hasOrgAdminCapabilities,
  jsonNoStore,
  NO_STORE_HEADERS,
  organizationPath,
  requireBffAdminAuth,
  requireBffAdminWrite,
  springAdminGet,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

export async function POST(request: Request) {
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  let raw: unknown;
  try {
    raw = await request.json();
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  const parsed = parseCreateGlAccountBody(raw);
  if (!parsed.ok) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  const created = await springAdminJson(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, "/accounts"),
    parsed.body,
  );
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}

export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!auth.effectiveCapabilities.includes("admin.business") && !hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const url = new URL(request.url);
  const status = url.searchParams.get("status") ?? "ACTIVE";
  const rows = await springAdminGet(
    auth.accessToken,
    `${organizationPath(auth.scope, "/accounts")}?status=${encodeURIComponent(status)}`,
  );
  if (rows instanceof Response) {
    return rows;
  }
  return jsonNoStore(rows);
}