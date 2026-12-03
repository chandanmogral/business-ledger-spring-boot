import { describe, expect, it } from "vitest";
import { validateScopeSelection } from "./access-context-shared";
import type { SafeAccessContext } from "./access-context-shared";

const context: SafeAccessContext = {
  userId: "u1",
  organizations: [
    {
      organizationId: "org-1",
      name: "Org",
      slug: "org",
      orgRole: "MEMBER",
      organizationCapabilities: [],
      capabilities: [],
      businesses: [
        {
          businessId: "b1",
          name: "B1",
          status: "ACTIVE",
          businessRole: "LEDGER_VIEWER",
          capabilities: ["nav.ledgers"],
        },
      ],
    },
  ],
};

describe("validateScopeSelection", () => {
  it("rejects unknown business ids", () => {
    const result = validateScopeSelection(context, {
      organizationId: "org-1",
      businessIds: ["b9"],
    });
    expect(result.ok).toBe(false);
  });

  it("returns effective capabilities for valid selection", () => {
    const result = validateScopeSelection(context, {
      organizationId: "org-1",
      businessIds: ["b1"],
    });
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.effectiveCapabilities).toContain("nav.ledgers");
    }
  });

  it("rejects unknown organization", () => {
    const result = validateScopeSelection(context, {
      organizationId: "org-missing",
      businessIds: [],
    });
    expect(result.ok).toBe(false);
  });

  it("defaults to first organization when org missing from url", () => {
    const result = validateScopeSelection(context, { organizationId: null, businessIds: [] });
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.scope.organizationId).toBe("org-1");
    }
  });
});