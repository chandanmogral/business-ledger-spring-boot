export type ShellNavItem = {
  id: string;
  label: string;
  shortLabel: string;
  href: string;
  group?: "primary" | "secondary";
  emphasis?: "action";
  /** Active only on this exact path, not on nested routes (so a list link is not highlighted on its add page). */
  exact?: boolean;
};
