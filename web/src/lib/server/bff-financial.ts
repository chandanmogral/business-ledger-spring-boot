import "server-only";
import { NextResponse } from "next/server";
import { normalizeAccessContext, validateScopeSelection, type SafeAccessContext, type ScopeSelection } from "./access-context";
import { getBffServerConfig } from "./env";
import { resolveSessionView } from "./bff-session-service";
import { getSessionTokenOrNull, unauthorized } from "./http/bff-route";
import { springAccessContext } from "./spring-api";
import { parseSpringJsonLossless } from "./parse-spring-json";

export const NO_STORE_HEADERS = {
  "Cache-Control": "no-store",
};

export type BffFinancialAuth = {
  accessToken: string;
  scope: ScopeSelection;
  accessContext: SafeAccessContext;
};

export function parseScopeFromRequestUrl(url: URL): ScopeSelection {
  const organizationId = url.searchParams.get("org") ?? url.searchParams.get("organizationId");
  const businessRaw = url.searchParams.get("business") ?? url.searchParams.get("businessIds");
  return {
    organizationId,
    businessIds: businessRaw
      ? businessRaw
          .split(",")
          .map((value) => value.trim())
          .filter(Boolean)
      : [],
  };
}

export function appendBusinessScope(query: URLSearchParams, businessIds: string[]): URLSearchParams {
  const merged = new URLSearchParams(query);
  for (const businessId of businessIds) {
    merged.append("businessId", businessId);
  }
  return merged;
}

export function ledgerAllowedInBusinessScope(ledgerBusinessId: string | null | undefined, scope: ScopeSelection): boolean {
  if (!scope.businessIds.length) {
    return true;
  }
  if (!ledgerBusinessId) {
    return false;
  }
  return scope.businessIds.includes(ledgerBusinessId);
}

export async function requireBffFinancialAuth(request: Request): Promise<BffFinancialAuth | NextResponse> {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const { view, credentials } = await resolveSessionView(sessionToken, true);
  if (!view.authenticated || !credentials) {
    return unauthorized();
  }
  const url = new URL(request.url);
  const selection = parseScopeFromRequestUrl(url);
  try {
    const accessContext = normalizeAccessContext(await springAccessContext(credentials.accessToken));
    const validated = validateScopeSelection(accessContext, selection);
    if (!validated.ok || !validated.scope.organizationId) {
      return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
    }
    return {
      accessToken: credentials.accessToken,
      scope: validated.scope,
      accessContext,
    };
  } catch {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
}

export async function springFinancialGet<T>(accessToken: string, path: string): Promise<T | NextResponse> {
  const { springApiBaseUrl } = getBffServerConfig();
  const response = await fetch(`${springApiBaseUrl}${path}`, {
    method: "GET",
    headers: {
      Accept: "application/json",
      Authorization: `Bearer ${accessToken}`,
    },
    cache: "no-store",
  });
  if (response.status === 401) {
    return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE_HEADERS });
  }
  if (response.status === 403) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (!response.ok) {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
  const text = await response.text();
  try {
    return parseSpringJsonLossless(text) as T;
  } catch {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
}

export function jsonNoStore(body: unknown, status = 200): NextResponse {
  return NextResponse.json(body, { status, headers: NO_STORE_HEADERS });
}

export function organizationPath(scope: ScopeSelection, suffix: string): string {
  return `/api/v1/organizations/${scope.organizationId}${suffix}`;
}