import { NextResponse } from "next/server";
import {
  hasOrgAdminCapabilities,
  jsonNoStore,
  organizationPath,
  requireBffAdminAuth,
  requireBffAdminWrite,
  springAdminGet,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { readJsonBody } from "@/lib/server/http/bff-route";

const ALLOWED = [
  "firstName",
  "lastName",
  "phonePrimary",
  "phoneSecondary",
  "email",
  "addressLine1",
  "addressLine2",
  "city",
  "stateRegion",
  "postalCode",
  "username",
  "password",
  "assignments",
] as const;

export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities) && !auth.effectiveCapabilities.includes("admin.business")) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: { "Cache-Control": "no-store" } });
  }
  const rows = await springAdminGet(auth.accessToken, organizationPath(auth.scope, "/users"));
  if (rows instanceof Response) {
    return rows;
  }
  return jsonNoStore(rows);
}

export async function POST(request: Request) {
  const auth = await requireBffAdminWrite(request, { idempotencyKey: true });
  if (auth instanceof Response) {
    return auth;
  }
  if (!hasOrgAdminCapabilities(auth.effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: { "Cache-Control": "no-store" } });
  }
  let raw: Record<string, unknown>;
  try {
    raw = (await readJsonBody(request)) as Record<string, unknown>;
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: { "Cache-Control": "no-store" } });
  }
  if (raw.confirmPassword !== undefined || raw.passwordHash !== undefined) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: { "Cache-Control": "no-store" } });
  }
  if (Object.keys(raw).some((key) => !ALLOWED.includes(key as (typeof ALLOWED)[number]))) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: { "Cache-Control": "no-store" } });
  }
  const body = Object.fromEntries(ALLOWED.filter((key) => raw[key] !== undefined).map((key) => [key, raw[key]]));
  const created = await springAdminJson(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, "/users"),
    body,
    request.headers.get("idempotency-key")?.trim(),
  );
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}
