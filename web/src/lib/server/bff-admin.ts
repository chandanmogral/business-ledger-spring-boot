import "server-only";
import { NextResponse } from "next/server";
import { deriveEffectiveCapabilities } from "@/lib/scope-capabilities";
import {
  NO_STORE_HEADERS,
  requireBffFinancialAuth,
  springFinancialGet,
  type BffFinancialAuth,
} from "./bff-financial";
import { getBffServerConfig } from "./env";
import { parseSpringJsonLossless } from "./parse-spring-json";
import { findBffSessionByTokenHash } from "./bff-session-repository";
import { resolveSessionView, verifyCsrf } from "./bff-session-service";
import { sha256 } from "./crypto";
import { assertBrowserOrigin, getSessionTokenOrNull, unauthorized } from "./http/bff-route";

export type BffAdminAuth = BffFinancialAuth & { effectiveCapabilities: string[] };

export function hasAdminWorkspaceAccess(capabilities: string[]): boolean {
  return capabilities.some(
    (cap) => cap === "admin.organization" || cap === "admin.business" || cap === "admin.invitations",
  );
}

export function hasOrgAdminCapabilities(capabilities: string[]): boolean {
  return capabilities.includes("admin.organization");
}

export function hasInvitationAdminCapabilities(capabilities: string[]): boolean {
  return capabilities.includes("admin.invitations");
}

export function businessInCallerScope(auth: BffAdminAuth, businessId: string): boolean {
  const org = auth.accessContext.organizations.find((row) => row.organizationId === auth.scope.organizationId);
  return Boolean(org?.businesses.some((business) => business.businessId === businessId));
}

export async function requireBffAdminAuth(request: Request): Promise<BffAdminAuth | NextResponse> {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  const org = auth.accessContext.organizations.find((o) => o.organizationId === auth.scope.organizationId);
  if (!org) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  const effectiveCapabilities = deriveEffectiveCapabilities(org, auth.scope.businessIds);
  if (!hasAdminWorkspaceAccess(effectiveCapabilities)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return { ...auth, effectiveCapabilities };
}

export type BffAdminWriteAuth = BffAdminAuth & { sessionToken: string };

export async function requireBffAdminWrite(
  request: Request,
  options?: { idempotencyKey?: boolean },
): Promise<BffAdminWriteAuth | NextResponse> {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return unauthorized();
  }
  const csrf = request.headers.get("x-csrf-token");
  if (!verifyCsrf(row, csrf)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (options?.idempotencyKey) {
    const idempotencyKey = request.headers.get("idempotency-key");
    if (!idempotencyKey || idempotencyKey.length < 8 || idempotencyKey.length > 200) {
      return NextResponse.json({ error: "Idempotency-Key required" }, { status: 400, headers: NO_STORE_HEADERS });
    }
  }
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  const { credentials } = await resolveSessionView(sessionToken, true);
  if (!credentials) {
    return unauthorized();
  }
  return { ...auth, accessToken: credentials.accessToken, sessionToken };
}

export async function springAdminGet<T>(accessToken: string, path: string): Promise<T | NextResponse> {
  return springFinancialGet<T>(accessToken, path);
}

export async function springAdminJson(
  accessToken: string,
  method: "POST" | "PATCH",
  path: string,
  body: unknown,
  idempotencyKey?: string,
): Promise<unknown | NextResponse> {
  const { springApiBaseUrl } = getBffServerConfig();
  const headers: Record<string, string> = {
    Accept: "application/json",
    "Content-Type": "application/json",
    Authorization: `Bearer ${accessToken}`,
  };
  if (idempotencyKey) {
    headers["Idempotency-Key"] = idempotencyKey;
  }
  let response: globalThis.Response;
  try {
    response = await fetch(`${springApiBaseUrl}${path}`, {
      method,
      headers,
      cache: "no-store",
      body: JSON.stringify(body),
    });
  } catch {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
  if (response.status === 401) {
    return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE_HEADERS });
  }
  if (response.status === 403) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (response.status === 409) {
    return NextResponse.json(
      { error: "Conflict", code: "idempotency_conflict" },
      { status: 409, headers: NO_STORE_HEADERS },
    );
  }
  if (response.status === 400) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  if (!response.ok) {
    return NextResponse.json({ error: "Upstream error" }, { status: response.status === 400 ? 400 : 502, headers: NO_STORE_HEADERS });
  }
  const text = await response.text();
  if (!text) {
    return null;
  }
  try {
    return parseSpringJsonLossless(text);
  } catch {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
}

export { organizationPath, NO_STORE_HEADERS, jsonNoStore } from "./bff-financial";