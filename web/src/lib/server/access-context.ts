import "server-only";
import type { SpringAccessContextResponse } from "./spring-api";
import {
  type SafeAccessContext,
  type ScopeSelection,
  parseScopeFromSearch,
  scopeExplicitInUrl,
  validateScopeSelection,
  capabilitiesWhileScopePending,
} from "../access-context-shared";

export type { SafeAccessContext, ScopeSelection };
export { parseScopeFromSearch, scopeExplicitInUrl, validateScopeSelection, capabilitiesWhileScopePending };

export function normalizeAccessContext(raw: SpringAccessContextResponse): SafeAccessContext {
  return {
    userId: raw.userId,
    organizations: raw.organizations.map((org) => ({
      organizationId: org.organizationId,
      name: org.name,
      slug: org.slug,
      orgRole: org.orgRole,
      organizationCapabilities: org.organizationCapabilities ?? org.capabilities ?? [],
      capabilities: org.organizationCapabilities ?? org.capabilities ?? [],
      businesses: org.businesses.map((business) => ({
        businessId: business.businessId,
        name: business.name,
        status: business.status,
        businessRole: business.businessRole,
        capabilities: business.capabilities ?? [],
      })),
    })),
  };
}