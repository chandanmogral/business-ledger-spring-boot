import type { ShellNavItem } from "./nav-items";

const NAV_DEFINITIONS: Array<{
  capability: string;
  item: ShellNavItem;
}> = [
  {
    capability: "nav.overview",
    item: { id: "overview", label: "Overview", shortLabel: "Overview", href: "/" },
  },
  {
    capability: "nav.ledgers",
    item: { id: "ledgers", label: "Businesses & ledgers", shortLabel: "Ledgers", href: "/ledgers" },
  },
  {
    capability: "nav.new_entry",
    item: { id: "new-entry", label: "New entry", shortLabel: "New", href: "/new-entry" },
  },
  {
    capability: "nav.activity",
    item: { id: "activity", label: "Activity & reports", shortLabel: "Activity", href: "/activity" },
  },
  {
    capability: "nav.admin",
    item: { id: "admin", label: "Administration", shortLabel: "Admin", href: "/admin" },
  },
  {
    capability: "nav.more",
    item: { id: "more", label: "More", shortLabel: "More", href: "/more" },
  },
];

export function navItemsForCapabilities(capabilities: string[], pathname: string): Array<ShellNavItem & { active: boolean }> {
  const set = new Set(capabilities);
  return NAV_DEFINITIONS.filter((entry) => set.has(entry.capability)).map((entry) => ({
    ...entry.item,
    active: pathname === entry.item.href || pathname.startsWith(`${entry.item.href}/`),
  }));
}