"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import styles from "./NavLink.module.css";

type NavLinkProps = {
  label: string;
  href: string;
  compact?: boolean;
  active?: boolean;
};

export function NavLink({ label, href, compact = false, active = false }: NavLinkProps) {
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
  const className = [styles.link, compact ? styles.linkCompact : "", active ? styles.linkActive : ""]
    .filter(Boolean)
    .join(" ");

  return (
    <Link href={destination} className={className} aria-current={active ? "page" : undefined}>
      {!compact && <span className={styles.dot} aria-hidden />}
      <span>{label}</span>
    </Link>
  );
}
