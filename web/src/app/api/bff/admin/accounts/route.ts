import { hasOrgAdminCapabilities, jsonNoStore, organizationPath, requireBffAdminAuth, springAdminGet } from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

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