import type { ScopeSelection } from "@/lib/access-context-shared";
import { scopeQuery } from "./financial-fetch";
import { getCsrfToken } from "./session-client";
import type { ExportCreateBody, ExportJob } from "@/lib/reports/export-contract";

export async function createReportExport(
  scope: ScopeSelection,
  body: ExportCreateBody,
  idempotencyKey: string,
): Promise<{ ok: true; data: ExportJob } | { ok: false; status: number }> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return { ok: false, status: 401 };
  }
  const query = scopeQuery(scope).toString();
  const url = query ? `/api/bff/financial/reports/exports?${query}` : "/api/bff/financial/reports/exports";
  try {
    const response = await fetch(url, {
      method: "POST",
      credentials: "same-origin",
      cache: "no-store",
      headers: {
        "Content-Type": "application/json",
        "X-CSRF-Token": csrf,
        "Idempotency-Key": idempotencyKey,
      },
      body: JSON.stringify(body),
    });
    if (!response.ok) {
      return { ok: false, status: response.status };
    }
    return { ok: true, data: (await response.json()) as ExportJob };
  } catch {
    return { ok: false, status: 0 };
  }
}

export function exportDownloadPath(scope: ScopeSelection, exportId: string): string {
  const query = scopeQuery(scope);
  return `/api/bff/financial/reports/exports/${exportId}/download?${query.toString()}`;
}
