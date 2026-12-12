import type { ShellNavItem } from "./nav-items";

const NAV_DEFINITIONS: Array<{
  capability: string;
  item: ShellNavItem;
}> = [
  {
    capability: "nav.platform",
    item: {
      id: "platform-organizations",
      label: "List Organizations",
      shortLabel: "Organizations",
      href: "/platform",
      group: "primary",
    },
  },
  {
    capability: "nav.platform",
    item: {
      id: "platform-new-organization",
      label: "Add Organization",
      shortLabel: "Add",
      href: "/platform/new",
      group: "primary",
      emphasis: "action",
    },
  },
  {
    capability: "nav.overview",
    item: { id: "overview", label: "Overview", shortLabel: "Overview", href: "/", group: "primary" },
  },
  {
    capability: "nav.ledgers",
    item: { id: "ledgers", label: "Ledgers", shortLabel: "Ledgers", href: "/ledgers", group: "primary" },
  },
  {
    capability: "nav.activity",
    item: { id: "activity", label: "Activity", shortLabel: "Activity", href: "/activity", group: "primary" },
  },
  {
    capability: "nav.activity",
    item: { id: "reports", label: "Reports", shortLabel: "Reports", href: "/reports", group: "primary" },
  },
  {
    capability: "nav.new_entry",
    item: {
      id: "new-entry",
      label: "New entry",
      shortLabel: "New",
      href: "/new-entry",
      group: "primary",
      emphasis: "action",
    },
  },
  {
    capability: "nav.approvals",
    item: { id: "approvals", label: "Approvals", shortLabel: "Approvals", href: "/approvals", group: "secondary" },
  },
  {
    capability: "nav.reminders",
    item: { id: "reminders", label: "Reminders", shortLabel: "Reminders", href: "/reminders", group: "secondary" },
  },
  {
    capability: "nav.admin",
    item: { id: "admin", label: "Administration", shortLabel: "Admin", href: "/admin", group: "secondary" },
  },
  {
    capability: "nav.more",
    item: { id: "settings", label: "Settings", shortLabel: "Settings", href: "/more", group: "secondary" },
  },
];

export function isNavItemActive(href: string, pathname: string, exact = false): boolean {
  if (exact) {
    return pathname === href;
  }
  if (href === "/") {
    return pathname === "/" || pathname === "/overview";
  }
  if (href === "/platform") {
    // The list owns its edit pages (/platform/<id>); the add page has its own link.
    return pathname === href || (pathname.startsWith("/platform/") && pathname !== "/platform/new");
  }
  if (href === "/more") {
    return pathname === "/more" || pathname === "/account" || pathname.startsWith("/account/");
  }
  return pathname === href || pathname.startsWith(`${href}/`);
}

export function navItemsForCapabilities(
  capabilities: string[],
  pathname: string,
): Array<ShellNavItem & { active: boolean }> {
  const set = new Set(capabilities);
  return NAV_DEFINITIONS.filter((entry) => set.has(entry.capability)).map((entry) => ({
    ...entry.item,
    active: isNavItemActive(entry.item.href, pathname, entry.item.exact),
  }));
}
