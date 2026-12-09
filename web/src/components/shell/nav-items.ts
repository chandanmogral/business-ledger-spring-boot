export type ShellNavItem = {
  id: string;
  label: string;
  shortLabel: string;
  href: string;
  group?: "primary" | "secondary";
  emphasis?: "action";
};
