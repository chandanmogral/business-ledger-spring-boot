import "server-only";
import { NextResponse } from "next/server";
import { SpringApiError } from "./spring-api";
import { resolveSessionView, verifyCsrf } from "./bff-session-service";
import { findBffSessionByTokenHash } from "./bff-session-repository";
import { sha256 } from "./crypto";
import { assertBrowserOrigin, getSessionTokenOrNull, unauthorized } from "./http/bff-route";

const NO_STORE = { "Cache-Control": "no-store" };

const TOP_LEVEL = ["name", "slug", "address", "billing", "firstAdmin"];
/** Name, slug and username are fixed after registration and have no field in an edit. */
const DETAILS_TOP_LEVEL = ["address", "billing", "primaryAdmin"];
const ADMIN_CONTACT = ["firstName", "lastName", "phone", "email"];
const ADDRESS = ["addressLine1", "addressLine2", "city", "stateRegion", "postalCode", "country"];
const BILLING = [
  "billDate",
  "billingEmail",
  "paidThroughDate",
  "billingAmountMinor",
  "pendingAmountMinor",
  "currency",
  "managerName",
];
/** No confirmation field: password confirmation is browser-only and is rejected if it is ever sent. */
const FIRST_ADMIN = ["firstName", "lastName", "phone", "email", "username", "password"];

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function pick(value: unknown, allowed: string[]): Record<string, unknown> | null {
  if (!isPlainObject(value) || Object.keys(value).some((key) => !allowed.includes(key))) {
    return null;
  }
  return Object.fromEntries(allowed.filter((key) => key in value).map((key) => [key, value[key]]));
}

/**
 * Allowlists the create-organization body field by field, at every level. Returns null for any unknown or
 * misplaced field so nothing unexpected (a confirmation password especially) is forwarded upstream.
 */
export function sanitizeCreateOrganizationBody(raw: unknown): Record<string, unknown> | null {
  const top = pick(raw, TOP_LEVEL);
  if (!top) {
    return null;
  }
  const address = pick(top.address, ADDRESS);
  const billing = pick(top.billing, BILLING);
  const firstAdmin = pick(top.firstAdmin, FIRST_ADMIN);
  if (!address || !billing || !firstAdmin) {
    return null;
  }
  return { ...top, address, billing, firstAdmin };
}

/** Allowlists the edit-details body. Returns null if it carries a fixed field (name, slug, username) or anything else. */
export function sanitizeUpdateDetailsBody(raw: unknown): Record<string, unknown> | null {
  const top = pick(raw, DETAILS_TOP_LEVEL);
  if (!top) {
    return null;
  }
  const address = pick(top.address, ADDRESS);
  const billing = pick(top.billing, BILLING);
  if (!address || !billing) {
    return null;
  }
  if (top.primaryAdmin === undefined || top.primaryAdmin === null) {
    return { address, billing };
  }
  const primaryAdmin = pick(top.primaryAdmin, ADMIN_CONTACT);
  return primaryAdmin ? { address, billing, primaryAdmin } : null;
}

export function sanitizePermanentBlockBody(raw: unknown): { reason: unknown; confirmSlug: unknown } | null {
  const body = pick(raw, ["reason", "confirmSlug"]);
  return body ? { reason: body.reason, confirmSlug: body.confirmSlug } : null;
}

/**
 * Maps an upstream failure to a distinct BFF response. Validation, conflict, authorization and not-found keep their
 * status and stable code; only genuine upstream faults become 502. The upstream body is never echoed wholesale.
 */
export function platformErrorResponse(error: unknown): NextResponse {
  if (error instanceof SpringApiError) {
    const code = typeof error.code === "string" ? error.code : undefined;
    const message = code && typeof error.detail === "string" ? error.detail : undefined;
    switch (error.status) {
      case 400:
        return NextResponse.json(
          { error: "Validation failed", code: code ?? "VALIDATION_FAILED", message },
          { status: 400, headers: NO_STORE },
        );
      case 401:
        return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE });
      case 403:
        return NextResponse.json({ error: "Forbidden", code: "FORBIDDEN" }, { status: 403, headers: NO_STORE });
      case 404:
        return NextResponse.json({ error: "Not found", code: code ?? "NOT_FOUND" }, { status: 404, headers: NO_STORE });
      case 409:
        return NextResponse.json(
          { error: "Conflict", code: code ?? "CONFLICT", message },
          { status: 409, headers: NO_STORE },
        );
      default:
        break;
    }
  }
  return NextResponse.json(
    { error: "Upstream error", code: "UPSTREAM_UNAVAILABLE" },
    { status: 502, headers: NO_STORE },
  );
}

/**
 * Resolves the platform-realm access token for a BFF request, or the response to return instead. Writes also
 * require an allowed browser Origin and a valid CSRF token.
 */
export async function requirePlatformAccessToken(request: Request, write: boolean): Promise<string | Response> {
  if (write) {
    const origin = assertBrowserOrigin(request);
    if (origin instanceof NextResponse) {
      return origin;
    }
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return unauthorized();
  }
  if (write && !verifyCsrf(row, request.headers.get("x-csrf-token"))) {
    return NextResponse.json({ error: "Forbidden", code: "FORBIDDEN" }, { status: 403, headers: NO_STORE });
  }
  const resolved = await resolveSessionView(sessionToken, false);
  if (!resolved.credentials || !resolved.view.authenticated) {
    return unauthorized();
  }
  if (resolved.view.realm !== "platform") {
    return NextResponse.json({ error: "Forbidden", code: "FORBIDDEN" }, { status: 403, headers: NO_STORE });
  }
  return resolved.credentials.accessToken;
}

export const PLATFORM_NO_STORE = NO_STORE;
