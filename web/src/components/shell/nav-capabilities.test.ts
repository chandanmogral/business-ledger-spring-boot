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
