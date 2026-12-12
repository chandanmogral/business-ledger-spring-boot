import "server-only";
import { NextResponse } from "next/server";
import { getBffServerConfig } from "./env";
import { NO_STORE_HEADERS } from "./bff-financial";
import { parseSpringJsonLossless } from "./parse-spring-json";

/** Spring approval error codes the UI may show (ApprovalException); anything else is reduced to a generic error. */
const SAFE_CODES = new Set([
  "VALIDATION_FAILED",
  "NOT_FOUND",
  "NOT_PENDING",
  "ALREADY_DECIDED",
  "NOT_AN_APPROVER",
  "OWN_SUBMISSION",
  "CANNOT_POST",
]);

/**
 * Calls a Spring approvals endpoint. Success bodies are parsed losslessly (paise stay exact). Approval failures keep
 * their status, stable code and safe message; other failures keep only their status class. Upstream bodies are never
 * echoed otherwise.
 */
export async function springApprovalsCall(
  accessToken: string,
  method: "GET" | "POST" | "PUT" | "DELETE",
  path: string,
  body?: unknown,
  safeCodes: ReadonlySet<string> = SAFE_CODES,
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
    return NextResponse.json({ error: "Upstream error", code: "network_error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
  const text = await response.text().catch(() => "");
  if (response.ok) {
    try {
      return NextResponse.json(text ? parseSpringJsonLossless(text) : { ok: true }, {
        status: response.status === 204 ? 200 : response.status,
        headers: NO_STORE_HEADERS,
      });
    } catch {
      return NextResponse.json({ error: "Upstream error", code: "parse_error" }, { status: 502, headers: NO_STORE_HEADERS });
    }
  }
  if (response.status === 401) {
    return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE_HEADERS });
  }
  if ([400, 403, 404, 409].includes(response.status)) {
    let parsed: { code?: unknown; message?: unknown } | null = null;
    try {
      parsed = text ? (JSON.parse(text) as { code?: unknown; message?: unknown }) : null;
    } catch {
      parsed = null;
    }
    const code = typeof parsed?.code === "string" && safeCodes.has(parsed.code) ? parsed.code : undefined;
    const message = code && typeof parsed?.message === "string" ? parsed.message : undefined;
    return NextResponse.json(
      { error: response.status === 403 ? "Forbidden" : response.status === 404 ? "Not found" : "Request failed", code, message },
      { status: response.status, headers: NO_STORE_HEADERS },
    );
  }
  return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
}

/** A decision note: optional, trimmed, at most 500 characters. Returns null when the body is not acceptable. */
export function sanitizeDecisionBody(raw: unknown): { note: string | null } | null {
  if (raw === null || raw === undefined) {
    return { note: null };
  }
  if (typeof raw !== "object" || Array.isArray(raw)) {
    return null;
  }
  const record = raw as Record<string, unknown>;
  if (Object.keys(record).some((key) => key !== "note")) {
    return null;
  }
  if (record.note === undefined || record.note === null) {
    return { note: null };
  }
  if (typeof record.note !== "string" || record.note.length > 500) {
    return null;
  }
  const note = record.note.trim();
  return { note: note || null };
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const SOURCES = new Set(["BUSINESS_ADMINS", "CUSTOM", "NONE"]);
const QUORUMS = new Set(["ANY", "ALL"]);

export function isUuid(value: string): boolean {
  return UUID.test(value);
}

/** A per-business approval rule. Returns null when anything is missing, unknown or malformed. */
export function sanitizeBusinessPolicyBody(raw: unknown): {
  approverSource: string;
  quorum: string;
  orgAdminRequired: boolean;
  approverUserIds: string[];
} | null {
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
    return null;
  }
  const record = raw as Record<string, unknown>;
  const allowed = new Set(["approverSource", "quorum", "orgAdminRequired", "approverUserIds"]);
  if (Object.keys(record).some((key) => !allowed.has(key))) {
    return null;
  }
  const { approverSource, quorum, orgAdminRequired, approverUserIds } = record;
  if (typeof approverSource !== "string" || !SOURCES.has(approverSource)) {
    return null;
  }
  if (typeof quorum !== "string" || !QUORUMS.has(quorum) || typeof orgAdminRequired !== "boolean") {
    return null;
  }
  const ids = approverUserIds ?? [];
  if (!Array.isArray(ids) || ids.length > 50 || ids.some((id) => typeof id !== "string" || !isUuid(id))) {
    return null;
  }
  return { approverSource, quorum, orgAdminRequired, approverUserIds: ids as string[] };
}

export type ResubmitBody = {
  revision: number;
  eventType: string | null;
  amountPaise: string;
  entryDate: string;
  description: string;
  reference: string | null;
  note: string | null;
};

const RESUBMIT_KEYS = new Set(["revision", "eventType", "amountPaise", "entryDate", "description", "reference", "note"]);

/** The corrected details of an entry that was sent back. Spring re-validates everything. */
export function sanitizeResubmitBody(raw: unknown): ResubmitBody | null {
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
    return null;
  }
  const record = raw as Record<string, unknown>;
  if (Object.keys(record).some((key) => !RESUBMIT_KEYS.has(key))) {
    return null;
  }
  const { revision, eventType, amountPaise, entryDate, description, reference, note } = record;
  if (typeof revision !== "number" || !Number.isInteger(revision) || revision < 1) {
    return null;
  }
  if (eventType !== undefined && eventType !== null && (typeof eventType !== "string" || !/^[A-Z_]{1,40}$/.test(eventType))) {
    return null;
  }
  const paise = typeof amountPaise === "number" && Number.isSafeInteger(amountPaise) ? String(amountPaise) : amountPaise;
  if (typeof paise !== "string" || !/^[1-9]\d{0,17}$/.test(paise)) {
    return null;
  }
  if (typeof entryDate !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(entryDate)) {
    return null;
  }
  if (typeof description !== "string" || !description.trim() || description.length > 500) {
    return null;
  }
  if (reference !== undefined && reference !== null && (typeof reference !== "string" || reference.length > 200)) {
    return null;
  }
  if (note !== undefined && note !== null && (typeof note !== "string" || note.length > 500)) {
    return null;
  }
  return {
    revision,
    eventType: typeof eventType === "string" ? eventType : null,
    amountPaise: paise,
    entryDate,
    description: description.trim(),
    reference: typeof reference === "string" && reference.trim() ? reference.trim() : null,
    note: typeof note === "string" && note.trim() ? note.trim() : null,
  };
}
