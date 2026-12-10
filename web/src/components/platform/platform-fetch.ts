import { getCsrfToken } from "@/lib/client/session-client";

export type PlatformWriteResult<T> =
  | { ok: true; data: T }
  | { ok: false; status: number; code?: string; message?: string };

/**
 * Sends a CSRF-protected JSON write to a platform BFF route. Failures keep their HTTP status and stable code so the
 * UI can say what went wrong instead of a generic error.
 */
export async function platformWrite<T>(url: string, method: "POST" | "PATCH" | "PUT", body: unknown): Promise<PlatformWriteResult<T>> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 0, code: "CSRF_MISSING", message: "Refresh the page and try again." };
  }
  let response: Response;
  try {
    response = await fetch(url, {
      method,
      credentials: "same-origin",
      headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
      body: JSON.stringify(body),
    });
  } catch {
    return { ok: false, status: 0, code: "UPSTREAM_UNAVAILABLE" };
  }
  let parsed: unknown = null;
  try {
    parsed = await response.json();
  } catch {
    parsed = null;
  }
  if (response.ok) {
    return { ok: true, data: parsed as T };
  }
  const error = (parsed ?? {}) as { code?: unknown; message?: unknown };
  return {
    ok: false,
    status: response.status,
    code: typeof error.code === "string" ? error.code : undefined,
    message: typeof error.message === "string" ? error.message : undefined,
  };
}
