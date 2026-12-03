import { deriveEffectiveCapabilities, minimalNavigationCapabilities } from "./scope-capabilities";

export type AccessContextBusiness = {
  businessId: string;
  name: string;
  status: string;
  businessRole: string | null;
  capabilities: string[];
};

export type AccessContextOrganization = {
  organizationId: string;
  name: string;
  slug: string;
  orgRole: string;
  organizationCapabilities: string[];
  capabilities: string[];
  businesses: AccessContextBusiness[];
};

export type SafeAccessContext = {
  userId: string;
  organizations: AccessContextOrganization[];
};

export type ScopeSelection = {
  organizationId: string | null;
  businessIds: string[];
};

export function parseScopeFromSearch(search: string): ScopeSelection {
  const params = new URLSearchParams(search.startsWith("?") ? search.slice(1) : search);
  const organizationId = params.get("org");
  const businessRaw = params.get("business");
  return {
    organizationId,
    businessIds: businessRaw
      ? businessRaw
          .split(",")
          .map((value) => value.trim())
          .filter(Boolean)
      : [],
  };
}

export function scopeExplicitInUrl(search: string): boolean {
  const params = new URLSearchParams(search.startsWith("?") ? search.slice(1) : search);
  return params.has("org") || params.has("business");
}

export function validateScopeSelection(
  context: SafeAccessContext,
  selection: ScopeSelection,
): { ok: true; scope: ScopeSelection; effectiveCapabilities: string[] } | { ok: false; reason: "forbidden" | "empty_org" } {
  if (!selection.organizationId) {
    const first = context.organizations[0];
    if (!first) {
      return { ok: false, reason: "empty_org" };
    }
    const scope = {
      organizationId: first.organizationId,
      businessIds: [] as string[],
    };
    return {
      ok: true,
      scope,
      effectiveCapabilities: deriveEffectiveCapabilities(first, scope.businessIds),
    };
  }
  const org = context.organizations.find((o) => o.organizationId === selection.organizationId);
  if (!org) {
    return { ok: false, reason: "forbidden" };
  }
  const allowed = new Set(org.businesses.map((b) => b.businessId));
  for (const id of selection.businessIds) {
    if (!allowed.has(id)) {
      return { ok: false, reason: "forbidden" };
    }
  }
  return {
    ok: true,
    scope: selection,
    effectiveCapabilities: deriveEffectiveCapabilities(org, selection.businessIds),
  };
}

export function capabilitiesWhileScopePending(): string[] {
  return minimalNavigationCapabilities();
}