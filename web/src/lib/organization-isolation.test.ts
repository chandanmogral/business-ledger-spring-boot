import { describe, expect, it } from "vitest";
import { validateScopeSelection } from "./access-context-shared";
import type { SafeAccessContext } from "./access-context-shared";

function buildTwoOrgContext(): SafeAccessContext {
  return {
    userId: "user-1",
    organizations: [
      {
        organizationId: "org-a",
        name: "Org A",
        slug: "org-a",
        orgRole: "ORG_ADMIN",
        organizationCapabilities: ["admin.organization"],
        capabilities: ["admin.organization"],
        businesses: [
          {
            businessId: "biz-a",
            name: "Business A",
            status: "ACTIVE",
            businessRole: null,
            capabilities: ["nav.ledgers"],
          },
        ],
      },
      {
        organizationId: "org-b",
        name: "Org B",
        slug: "org-b",
        orgRole: "MEMBER",
        organizationCapabilities: [],
        capabilities: [],
        businesses: [
          {
            businessId: "biz-b",
            name: "Business B",
            status: "ACTIVE",
            businessRole: "LEDGER_VIEWER",
            capabilities: ["nav.ledgers"],
          },
        ],
      },
    ],
  };
}

describe("organization isolation scope validation", () => {
  it("rejects business B submitted under organization A", () => {
    const result = validateScopeSelection(buildTwoOrgContext(), {
      organizationId: "org-a",
      businessIds: ["biz-b"],
    });
    expect(result.ok).toBe(false);
  });

  it("rejects unknown organization selection", () => {
    const result = validateScopeSelection(buildTwoOrgContext(), {
      organizationId: "org-z",
      businessIds: [],
    });
    expect(result.ok).toBe(false);
  });

  it("allows organization B only when present in context", () => {
    const result = validateScopeSelection(buildTwoOrgContext(), {
      organizationId: "org-b",
      businessIds: ["biz-b"],
    });
    expect(result.ok).toBe(true);
  });
});