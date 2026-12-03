export type ShellNavItem = {
  id: string;
  label: string;
  shortLabel: string;
  /** Route paths are wired in later phases; foundation uses placeholders only. */
  href: string;
};

/** Primary navigation slots for future routes (no live business workflows in Phase 1). */
export const SHELL_NAV_ITEMS: ShellNavItem[] = [
  { id: "overview", label: "Overview", shortLabel: "Overview", href: "#overview" },
  {
    id: "ledgers",
    label: "Businesses & ledgers",
    shortLabel: "Ledgers",
    href: "#ledgers",
  },
  { id: "new-entry", label: "New entry", shortLabel: "New", href: "#new-entry" },
  {
    id: "activity",
    label: "Activity & reports",
    shortLabel: "Activity",
    href: "#activity",
  },
  { id: "more", label: "More", shortLabel: "More", href: "#more" },
];