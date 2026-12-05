import type { ScopeSelection } from "./access-context-shared";

export function normalizedBusinessIds(businessIds: string[]): string[] {
  return [...businessIds].map((id) => id.trim()).filter(Boolean).sort();
}

export function scopeSelectionKey(scope: ScopeSelection): string {
  const org = scope.organizationId ?? "";
  const businesses = normalizedBusinessIds(scope.businessIds).join(",");
  return `${org}|${businesses}`;
}

/** True when organization and business filter selection match the saved recovery scope. */
export function recoveryScopeMatchesActive(recordScope: ScopeSelection, activeScope: ScopeSelection): boolean {
  if (recordScope.organizationId !== activeScope.organizationId) {
    return false;
  }
  return scopeSelectionKey(recordScope) === scopeSelectionKey(activeScope);
}