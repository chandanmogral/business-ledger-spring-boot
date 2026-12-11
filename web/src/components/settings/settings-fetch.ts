import { getCsrfToken } from "@/lib/client/session-client";

export type SettingsResult<T> = { ok: true; data: T } | { ok: false; status: number; message?: string };

async function parse<T>(response: Response): Promise<SettingsResult<T>> {
  const body = (await response.json().catch(() => null)) as (T & { message?: unknown }) | null;
  if (response.ok) {
    return { ok: true, data: body as T };
  }
  const message = body && typeof body.message === "string" ? body.message : undefined;
  return { ok: false, status: response.status, message };
}

export async function getJson<T>(url: string): Promise<SettingsResult<T>> {
  try {
    return await parse<T>(await fetch(url, { credentials: "same-origin", cache: "no-store" }));
  } catch {
    return { ok: false, status: 0 };
  }
}

/** A CSRF-protected JSON write to a BFF route. */
export async function sendJson<T>(
  url: string,
  method: "POST" | "PUT" | "PATCH" | "DELETE",
  body: unknown,
): Promise<SettingsResult<T>> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 0, message: "Refresh the page and try again." };
  }
  try {
    return await parse<T>(
      await fetch(url, {
        method,
        credentials: "same-origin",
        headers: { "Content-Type": "application/json", "X-CSRF-Token": csrf },
        body: JSON.stringify(body),
      }),
    );
  } catch {
    return { ok: false, status: 0 };
  }
}

/** A plain-language message for a failed settings request. */
export function failureText(result: { status: number; message?: string }, fallback: string): string {
  if (result.status === 400 && result.message) {
    return `${result.message}.`.replace(/\.\.$/, ".");
  }
  if (result.status === 401) {
    return "Your session has ended. Sign in again.";
  }
  if (result.status === 403) {
    return "You are not allowed to change this.";
  }
  if (result.status === 0) {
    return "The server could not be reached. Nothing was changed; try again.";
  }
  return fallback;
}
