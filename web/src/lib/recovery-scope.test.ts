import { describe, expect, it } from "vitest";
import { recoveryScopeMatchesActive } from "./recovery-scope";

describe("recoveryScopeMatchesActive", () => {
  it("matches when organization and business filters are identical", () => {
    const saved = { organizationId: "org-1", businessIds: ["b2", "b1"] };
    const active = { organizationId: "org-1", businessIds: ["b1", "b2"] };
    expect(recoveryScopeMatchesActive(saved, active)).toBe(true);
  });

  it("fails when organization differs", () => {
    expect(
      recoveryScopeMatchesActive(
        { organizationId: "org-1", businessIds: [] },
        { organizationId: "org-2", businessIds: [] },
      ),
    ).toBe(false);
  });

  it("fails when business selection differs with same organization", () => {
    expect(
      recoveryScopeMatchesActive(
        { organizationId: "org-1", businessIds: ["biz-a"] },
        { organizationId: "org-1", businessIds: ["biz-b"] },
      ),
    ).toBe(false);
  });

  it("fails when saved attempt used org-wide scope but UI narrowed businesses", () => {
    expect(
      recoveryScopeMatchesActive(
        { organizationId: "org-1", businessIds: [] },
        { organizationId: "org-1", businessIds: ["biz-a"] },
      ),
    ).toBe(false);
  });
});