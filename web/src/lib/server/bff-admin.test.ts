import { describe, expect, it } from "vitest";
import { hasAdminWorkspaceAccess, hasInvitationAdminCapabilities, hasOrgAdminCapabilities } from "./bff-admin";

describe("admin capability presentation gates", () => {
  it("requires an administration capability for the workspace", () => {
    expect(hasAdminWorkspaceAccess(["read.ledger"])).toBe(false);
    expect(hasAdminWorkspaceAccess(["admin.business"])).toBe(true);
    expect(hasOrgAdminCapabilities(["admin.organization"])).toBe(true);
    expect(hasInvitationAdminCapabilities(["admin.business"])).toBe(false);
    expect(hasInvitationAdminCapabilities(["admin.invitations"])).toBe(true);
  });
});