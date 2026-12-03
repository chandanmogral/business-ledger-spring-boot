import { describe, expect, it } from "vitest";
import { deriveEffectiveCapabilities } from "./scope-capabilities";
import type { AccessContextOrganization } from "./access-context-shared";

const viewerBusiness = {
  businessId: "b-viewer",
  name: "Viewer Biz",
  status: "ACTIVE",
  businessRole: "LEDGER_VIEWER",
  capabilities: ["nav.overview", "nav.ledgers", "nav.activity", "nav.more", "read.reports"],
};

const adminBusiness = {
  businessId: "b-admin",
  name: "Admin Biz",
  status: "ACTIVE",
  businessRole: "BUSINESS_ADMIN",
  capabilities: [
    "nav.overview",
    "nav.ledgers",
    "nav.activity",
    "nav.more",
    "read.reports",
    "nav.new_entry",
    "nav.admin",
    "write.ledger_entry",
    "write.transfer",
    "write.reversal",
    "admin.business",
  ],
};

const memberOrg: AccessContextOrganization = {
  organizationId: "org-1",
  name: "Org",
  slug: "org",
  orgRole: "MEMBER",
  organizationCapabilities: [],
  capabilities: [],
  businesses: [viewerBusiness, adminBusiness],
};

describe("deriveEffectiveCapabilities", () => {
  it("union across all businesses when none selected", () => {
    const caps = deriveEffectiveCapabilities(memberOrg, []);
    expect(caps).toContain("nav.admin");
    expect(caps).toContain("read.reports");
  });

  it("narrows to viewer business without admin navigation", () => {
    const caps = deriveEffectiveCapabilities(memberOrg, ["b-viewer"]);
    expect(caps).toContain("nav.ledgers");
    expect(caps).not.toContain("nav.admin");
    expect(caps).not.toContain("write.transfer");
  });

  it("includes admin capabilities when only admin business selected", () => {
    const caps = deriveEffectiveCapabilities(memberOrg, ["b-admin"]);
    expect(caps).toContain("nav.admin");
    expect(caps).toContain("write.transfer");
  });

  it("uses organization capabilities for ORG_ADMIN", () => {
    const orgAdmin: AccessContextOrganization = {
      ...memberOrg,
      orgRole: "ORG_ADMIN",
      organizationCapabilities: ["admin.organization", "nav.overview"],
      capabilities: ["admin.organization", "nav.overview"],
    };
    expect(deriveEffectiveCapabilities(orgAdmin, ["b-viewer"])).toEqual([
      "admin.organization",
      "nav.overview",
    ]);
  });
});