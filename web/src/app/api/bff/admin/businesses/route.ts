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
  const auth = await requireBffAdminWrite(request, { idempotencyKey: true });
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: { "Cache-Control": "no-store" } });
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const idempotencyKey = request.headers.get("idempotency-key")?.trim() ?? "";
  const created = await springAdminJson(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, "/businesses"),
    body,
    idempotencyKey,
  );
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}