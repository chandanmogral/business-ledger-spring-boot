import { getCsrfToken } from "./session-client";
import type { ScopeSelection } from "@/lib/access-context-shared";

export type WriteErrorBody = {
  error?: string;
  code?: string;
  message?: string;
};

export type WriteResult<T> =
  | { ok: true; data: T }
  | {
      ok: false;
      status: number;
      body: WriteErrorBody;
      retryable?: boolean;
      /** True when the server may have committed before the client lost the response (timeout / incomplete response). */
      ambiguous?: boolean;
    };

const DEFAULT_WRITE_TIMEOUT_MS = 60_000;
let writeTimeoutMs = DEFAULT_WRITE_TIMEOUT_MS;

/** Test-only hook; resets automatically via vitest afterEach in financial-write.test.ts */
export function __setFinancialWriteTimeoutMsForTests(ms: number): void {
  writeTimeoutMs = ms;
}

export function __resetFinancialWriteTimeoutMsForTests(): void {
  writeTimeoutMs = DEFAULT_WRITE_TIMEOUT_MS;
}

function scopeQuery(scope: ScopeSelection): string {
  const params = new URLSearchParams();
  if (scope.organizationId) {
    params.set("org", scope.organizationId);
  }
  if (scope.businessIds.length > 0) {
    params.set("business", scope.businessIds.join(","));
  }
  const query = params.toString();
  return query ? `?${query}` : "";
}

export function isWriteConflict(result: WriteResult<unknown>): boolean {
  return !result.ok && result.status === 409;
}

export function isWriteRetryable(result: WriteResult<unknown>): boolean {
  if (result.ok || isWriteConflict(result)) {
    return false;
  }
  if (result.retryable) {
    return true;
  }
  return result.status === 502 || result.status === 503 || result.status === 504;
}

export function shouldOfferWriteRetry(result: WriteResult<unknown>): boolean {
  return isWriteRetryable(result);
}

export function writeFailureMessage(result: WriteResult<unknown>): string {
  if (result.ok) {
    return "";
  }
  if (result.body.code === "timeout") {
    return "The request timed out. The server may still have posted this entry — check the ledger, then retry with the same idempotency key if unsure.";
  }
  if (result.body.code === "network_error") {
    return "Network error. The server may still have posted this entry. Retry with the same idempotency key only if you have not changed the form.";
  }
  if (result.body.code === "unresolved_write_attempt") {
    return "Another uncertain financial write is still open for this session. Retry, check, or abandon that attempt before starting a different write.";
  }
  if (result.body.code === "unresolved_legacy_write") {
    return "An uncertain write is reserved but the original request is unknown. Check ledger history and abandon before submitting.";
  }
  if (result.body.message) {
    return result.body.message;
  }
  return result.body.error ?? "Submission failed.";
}

export async function financialWriteJson<T>(
  path: string,
  scope: ScopeSelection,
  body: unknown,
  idempotencyKey: string,
): Promise<WriteResult<T>> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 401, body: { error: "Unauthenticated" } };
  }
  const url = `${path}${scopeQuery(scope)}`;
  const serializedBody = JSON.stringify(body);
  const controller = new AbortController();
  const timeoutId = setTimeout(() => controller.abort(), writeTimeoutMs);
  try {
    const response = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      cache: "no-store",
      signal: controller.signal,
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
        "X-CSRF-Token": csrf,
        "Idempotency-Key": idempotencyKey,
      },
      body: serializedBody,
    });
    let text = "";
    try {
      text = await response.text();
    } catch {
      return {
        ok: false,
        status: 0,
        body: { code: "network_error", message: "Could not read the server response." },
        retryable: true,
        ambiguous: true,
      };
    }
    let parsed: WriteErrorBody | T = {};
    if (text) {
      try {
        parsed = JSON.parse(text) as WriteErrorBody | T;
      } catch {
        parsed = { error: "Invalid response" };
      }
    }
    if (!response.ok) {
      return {
        ok: false,
        status: response.status,
        body: parsed as WriteErrorBody,
        retryable: response.status >= 500,
      };
    }
    return { ok: true, data: parsed as T };
  } catch (error) {
    if (error instanceof Error && error.name === "AbortError") {
      return {
        ok: false,
        status: 0,
        body: { code: "timeout", message: "Request timed out." },
        retryable: true,
        ambiguous: true,
      };
    }
    return {
      ok: false,
      status: 0,
      body: { code: "network_error", message: "Network request failed." },
      retryable: true,
      ambiguous: true,
    };
  } finally {
    clearTimeout(timeoutId);
  }
}

export function createIdempotencyKey(): string {
  return crypto.randomUUID();
}