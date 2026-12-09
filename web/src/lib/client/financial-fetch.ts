import type { ScopeSelection } from "@/lib/access-context-shared";

/** Ledger list used by the dashboard totals and the ledgers page. Both pass the active shell scope. */
export const FINANCIAL_LEDGER_LIST_PATH = "/api/bff/financial/ledgers";

export function scopeQuery(scope: ScopeSelection): URLSearchParams {
  const params = new URLSearchParams();
  if (scope.organizationId) {
    params.set("org", scope.organizationId);
  }
  if (scope.businessIds.length > 0) {
    params.set("business", scope.businessIds.join(","));
  }
  return params;
}

export async function fetchFinancialJson<T>(path: string, scope: ScopeSelection): Promise<{ ok: true; data: T } | { ok: false; status: number }> {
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
  const data = (await response.json()) as T;
  return { ok: true, data };
}

export function fetchLedgerList<T>(scope: ScopeSelection) {
  return fetchFinancialJson<T>(FINANCIAL_LEDGER_LIST_PATH, scope);
}