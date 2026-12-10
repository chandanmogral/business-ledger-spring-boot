import { describe, expect, it } from "vitest";
import { isNavItemActive, navItemsForCapabilities } from "./nav-capabilities";

describe("navItemsForCapabilities", () => {
  it("shows activity and reports together only when activity navigation is allowed", () => {
    const items = navItemsForCapabilities(
      ["nav.overview", "nav.ledgers", "nav.new_entry", "nav.activity", "nav.admin", "nav.more"],
      "/activity",
    );
    expect(items.map((item) => item.id)).toEqual([
      "overview",
      "ledgers",
      "new-entry",
      "activity",
      "reports",
      "admin",
      "settings",
    ]);
    expect(items.find((item) => item.id === "activity")?.active).toBe(true);
    expect(items.find((item) => item.id === "reports")?.active).toBe(false);
    expect(items.find((item) => item.id === "new-entry")?.emphasis).toBe("action");
    expect(items.find((item) => item.id === "admin")?.group).toBe("secondary");
  });

  it("hides administration and new entry without those capabilities", () => {
    const items = navItemsForCapabilities(["nav.overview", "nav.ledgers", "nav.activity", "nav.more"], "/reports");
    expect(items.map((item) => item.id)).toEqual(["overview", "ledgers", "activity", "reports", "settings"]);
    expect(items.find((item) => item.id === "reports")?.active).toBe(true);
  });
});

describe("platform navigation", () => {
  it("lists and adds organizations only with the platform capability", () => {
    expect(navItemsForCapabilities(["nav.more"], "/platform").map((item) => item.id)).toEqual(["settings"]);
    const items = navItemsForCapabilities(["nav.platform", "nav.more"], "/platform");
    expect(items.map((item) => [item.id, item.label])).toEqual([
      ["platform-organizations", "List Organizations"],
      ["platform-new-organization", "Add Organization"],
      ["settings", "Settings"],
    ]);
    expect(items.find((item) => item.id === "platform-organizations")?.active).toBe(true);
    expect(items.find((item) => item.id === "platform-new-organization")?.active).toBe(false);
  });

  it("highlights only Add Organization on the add page", () => {
    const items = navItemsForCapabilities(["nav.platform", "nav.more"], "/platform/new");
    expect(items.find((item) => item.id === "platform-organizations")?.active).toBe(false);
    expect(items.find((item) => item.id === "platform-new-organization")?.active).toBe(true);
  });

  it("keeps List Organizations highlighted on an organization edit page", () => {
    const items = navItemsForCapabilities(["nav.platform", "nav.more"], "/platform/2f0b6a8e-6f43-4d38-9a3a-0c5d2a7c1e11");
    expect(items.find((item) => item.id === "platform-organizations")?.active).toBe(true);
    expect(items.find((item) => item.id === "platform-new-organization")?.active).toBe(false);
  });
});

describe("isNavItemActive", () => {
  it("does not treat every route as the overview", () => {
    expect(isNavItemActive("/", "/")).toBe(true);
    expect(isNavItemActive("/", "/overview")).toBe(true);
    expect(isNavItemActive("/", "/ledgers")).toBe(false);
  });

  it("matches nested ledger routes and account settings", () => {
    expect(isNavItemActive("/ledgers", "/ledgers/abc/entries/1")).toBe(true);
    expect(isNavItemActive("/more", "/account/password")).toBe(true);
    expect(isNavItemActive("/activity", "/reports")).toBe(false);
  });
});
