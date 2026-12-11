import type { ScopeSelection } from "@/lib/access-context-shared";
import { scopeQuery } from "./financial-fetch";
import { getCsrfToken } from "./session-client";

export async function fetchAdminJson<T>(
  path: string,
  scope: ScopeSelection,
): Promise<{ ok: true; data: T } | { ok: false; status: number }> {
  const [pathname, search = ""] = path.split("?");
  const merged = new URLSearchParams(search);
  for (const [key, value] of scopeQuery(scope)) {
    merged.set(key, value);
  }
  const url = merged.size ? `${pathname}?${merged.toString()}` : pathname;
  const response = await fetch(url, {
    method: "GET",
    credentials: "same-origin",
    cache: "no-store",
  });
  if (!response.ok) {
    return { ok: false, status: response.status };
  }
  return { ok: true, data: (await response.json()) as T };
}

export async function adminWriteJson<T>(
  path: string,
  scope: ScopeSelection,
  method: "POST" | "PATCH" | "PUT",
  body: unknown,
  options?: { idempotencyKey?: string },
): Promise<{ ok: true; data: T } | { ok: false; status: number }> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 401 };
  }
  const merged = scopeQuery(scope);
  const query = merged.toString();
  const url = query ? `${path}?${query}` : path;
  const headers: Record<string, string> = {
    "Content-Type": "application/json",
    "X-CSRF-Token": csrf,
  };
  if (options?.idempotencyKey) {
    headers["Idempotency-Key"] = options.idempotencyKey;
  }
  let response: Response;
  try {
    response = await fetch(url, {
      method,
      headers,
      credentials: "same-origin",
      cache: "no-store",
      body: JSON.stringify(body),
    });
  } catch {
    return { ok: false, status: 0 };
  }
  if (!response.ok) {
    return { ok: false, status: response.status };
  }
  if (response.status === 204) {
    return { ok: true, data: null as T };
  }
  return { ok: true, data: (await response.json()) as T };
}