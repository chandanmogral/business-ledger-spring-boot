import { readWriteJsonBody } from "@/lib/server/bff-financial-write";
import { springFinancialPost } from "@/lib/server/bff-financial-write";
import { jsonNoStore, organizationPath, requireBffAdminWrite } from "@/lib/server/bff-admin";
import { businessInCallerScope } from "@/lib/server/bff-admin";
import { NextResponse } from "next/server";

export async function POST(request: Request) {
  const auth = await requireBffAdminWrite(request, { idempotencyKey: true });
  if (auth instanceof Response) {
    return auth;
  }
  if (!auth.effectiveCapabilities.includes("admin.business") && !auth.effectiveCapabilities.includes("admin.organization")) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: { "Cache-Control": "no-store" } });
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const businessId = typeof body === "object" && body && "businessId" in body ? String((body as { businessId?: string }).businessId ?? "") : "";
  if (!businessId || !businessInCallerScope(auth, businessId)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: { "Cache-Control": "no-store" } });
  }
  const idempotencyKey = request.headers.get("idempotency-key")?.trim() ?? "";
  const created = await springFinancialPost(
    auth.accessToken,
    organizationPath(auth.scope, "/ledgers"),
    body,
    idempotencyKey,
  );
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}