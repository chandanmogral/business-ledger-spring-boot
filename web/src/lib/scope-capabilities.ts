import type { AccessContextOrganization } from "./access-context-shared";

/** Union selected businesses' server-provided capability tokens for navigation. */
export function deriveEffectiveCapabilities(
  org: AccessContextOrganization | null | undefined,
  selectedBusinessIds: string[],
): string[] {
  if (!org) {
    return [];
  }
  if (org.orgRole === "ORG_ADMIN") {
    return org.organizationCapabilities.length > 0 ? org.organizationCapabilities : org.capabilities;
  }
  const businesses = org.businesses;
  const targets =
    selectedBusinessIds.length === 0
      ? businesses
      : businesses.filter((b) => selectedBusinessIds.includes(b.businessId));
  const merged = new Set<string>();
  for (const business of targets) {
    for (const capability of business.capabilities ?? []) {
      merged.add(capability);
    }
  }
  if (merged.size === 0) {
    merged.add("nav.more");
  }
  return [...merged];
}

export function minimalNavigationCapabilities(): string[] {
  return ["nav.more"];
}