"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { NavIcon } from "./icons";
import styles from "./NavLink.module.css";

type NavLinkProps = {
  id: string;
  label: string;
  href: string;
  compact?: boolean;
  active?: boolean;
  emphasis?: "action";
};

export function NavLink({ id, label, href, compact = false, active = false, emphasis }: NavLinkProps) {
  const search = useSearchParams();
  const params = new URLSearchParams();
  const org = search.get("org");
  const business = search.get("business");
  if (org) {
    params.set("org", org);
  }
  if (business) {
    params.set("business", business);
  }
  const query = params.toString();
  const destination = query ? `${href}?${query}` : href;
  const className = [
    styles.link,
    compact ? styles.linkCompact : "",
    emphasis === "action" ? styles.linkAction : "",
    active ? styles.linkActive : "",
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <Link href={destination} className={className} aria-current={active ? "page" : undefined}>
      <NavIcon id={id} active={active} />
      <span>{label}</span>
    </Link>
  );
}
