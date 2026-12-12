import "server-only";
import { NextResponse } from "next/server";
import { resolveSessionView } from "./bff-session-service";
import { getBffServerConfig } from "./env";
import { getSessionTokenOrNull, unauthorized } from "./http/bff-route";

export const ACCOUNT_NO_STORE = { "Cache-Control": "no-store" };

/** The signed-in user's Spring access token for a read, or the response to return instead. */
export async function requireSignedInRead(): Promise<string | NextResponse> {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const resolved = await resolveSessionView(sessionToken, false);
  if (!resolved.credentials || !resolved.view.authenticated) {
    return unauthorized();
  }
  return resolved.credentials.accessToken;
}

/**
 * Calls a Spring account endpoint for the signed-in user. Validation failures keep their status and the server's
 * safe message; authorization failures keep their status; anything else becomes 502. Upstream bodies are not echoed.
 */
export async function springAccountCall(
  accessToken: string,
  method: "GET" | "PUT" | "PATCH" | "POST" | "DELETE",
  path: string,
  body?: unknown,
): Promise<NextResponse> {
  const { springApiBaseUrl } = getBffServerConfig();
  let response: Response;
  try {
    response = await fetch(`${springApiBaseUrl}${path}`, {
      method,
      cache: "no-store",
      headers: {
        Accept: "application/json",
        Authorization: `Bearer ${accessToken}`,
        ...(body === undefined ? {} : { "Content-Type": "application/json" }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: ACCOUNT_NO_STORE });
  }
  if (response.ok) {
    const text = await response.text();
    return NextResponse.json(text ? JSON.parse(text) : { ok: true }, { headers: ACCOUNT_NO_STORE });
  }
  if (response.status === 400) {
    const parsed = (await response.json().catch(() => null)) as { message?: unknown } | null;
    const message = typeof parsed?.message === "string" ? parsed.message : undefined;
    return NextResponse.json({ error: "Validation failed", message }, { status: 400, headers: ACCOUNT_NO_STORE });
  }
  if (response.status === 401 || response.status === 403) {
    return NextResponse.json(
      { error: response.status === 401 ? "Unauthenticated" : "Forbidden" },
      { status: response.status, headers: ACCOUNT_NO_STORE },
    );
  }
  return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: ACCOUNT_NO_STORE });
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Returns only the allowed keys, or null when anything else is present or a value has the wrong type. */
function allowlist(
  raw: unknown,
  fields: Record<string, "string" | "boolean" | "nullableString">,
): Record<string, unknown> | null {
  if (!isPlainObject(raw) || Object.keys(raw).some((key) => !(key in fields))) {
    return null;
  }
  for (const [key, kind] of Object.entries(fields)) {
    const value = raw[key];
    if (value === undefined) {
      continue;
    }
    const ok =
      kind === "boolean"
        ? typeof value === "boolean"
        : kind === "string"
          ? typeof value === "string"
          : value === null || typeof value === "string";
    if (!ok) {
      return null;
    }
  }
  return Object.fromEntries(Object.keys(fields).filter((key) => key in raw).map((key) => [key, raw[key]]));
}

/** Own-profile edits. Email, username and ids are not editable and are rejected if sent. */
export function sanitizeProfileBody(raw: unknown) {
  return allowlist(raw, {
    firstName: "string",
    lastName: "string",
    phonePrimary: "string",
    phoneSecondary: "nullableString",
    addressLine1: "nullableString",
    addressLine2: "nullableString",
    city: "nullableString",
    stateRegion: "nullableString",
    postalCode: "nullableString",
  });
}

/** Account-level reminders and walkthrough. Each flag is optional: true sets, false clears. */
export function sanitizePreferencesBody(raw: unknown) {
  const body = allowlist(raw, { passkeyReminderMuted: "boolean", passwordReminderMuted: "boolean", tourCompleted: "boolean" });
  return body && Object.keys(body).length > 0 ? body : null;
}

/** Organization configuration. Organization admins only; Spring enforces this as well. */
export function sanitizeOrganizationConfigurationBody(raw: unknown) {
  const body = allowlist(raw, {
    timezone: "string",
    ledgerLoggerEntryApprovalRequired: "boolean",
    approvalApproverSource: "string",
    approvalQuorum: "string",
    approvalOrgAdminRequired: "boolean",
    approvalOrgAdminOverride: "boolean",
  });
  return body && Object.keys(body).length > 0 ? body : null;
}

/** Known notification types (ADR-0005). Anything else is refused before reaching Spring. */
export const NOTIFICATION_TYPES = [
  "ENTRY_APPROVAL_REQUESTED",
  "ENTRY_APPROVED",
  "ENTRY_REJECTED",
  "ENTRY_CHANGES_REQUESTED",
  "MEMBER_JOINED",
] as const;

/** `{ enabled?: boolean, types?: { TYPE: boolean } }`, with at least one change. */
export function sanitizeNotificationSettingsBody(
  raw: unknown,
): { enabled?: boolean; types?: Record<string, boolean> } | null {
  if (!isPlainObject(raw) || Object.keys(raw).some((key) => key !== "enabled" && key !== "types")) {
    return null;
  }
  const body: { enabled?: boolean; types?: Record<string, boolean> } = {};
  if (raw.enabled !== undefined) {
    if (typeof raw.enabled !== "boolean") return null;
    body.enabled = raw.enabled;
  }
  if (raw.types !== undefined) {
    if (!isPlainObject(raw.types)) return null;
    const types: Record<string, boolean> = {};
    for (const [key, value] of Object.entries(raw.types)) {
      if (!(NOTIFICATION_TYPES as readonly string[]).includes(key) || typeof value !== "boolean") return null;
      types[key] = value;
    }
    if (Object.keys(types).length > 0) body.types = types;
  }
  return Object.keys(body).length > 0 ? body : null;
}

export function sanitizePasskeyRenameBody(raw: unknown): { label: string } | null {
  const body = allowlist(raw, { label: "string" });
  const label = typeof body?.label === "string" ? body.label.trim() : "";
  return label && label.length <= 64 ? { label } : null;
}

/** Removing a passkey needs a fresh passkey assertion; only its challenge id and assertion are forwarded. */
export function sanitizePasskeyRevokeBody(raw: unknown): { challengeId: string; assertion: unknown } | null {
  if (!isPlainObject(raw) || Object.keys(raw).some((key) => key !== "challengeId" && key !== "assertion")) {
    return null;
  }
  if (typeof raw.challengeId !== "string" || !isPlainObject(raw.assertion)) {
    return null;
  }
  return { challengeId: raw.challengeId, assertion: raw.assertion };
}

export const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function invalidRequest(): NextResponse {
  return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: ACCOUNT_NO_STORE });
}
