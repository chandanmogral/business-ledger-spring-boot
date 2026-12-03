"use client";

import styles from "./NavLink.module.css";

type NavLinkProps = {
  label: string;
  href: string;
  compact?: boolean;
  active?: boolean;
};

export function NavLink({ label, href, compact = false, active = false }: NavLinkProps) {
  const className = [
    styles.link,
    compact ? styles.linkCompact : "",
    active ? styles.linkActive : "",
    styles.linkDisabled,
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <a
      href={href}
      className={className}
      aria-current={active ? "page" : undefined}
      aria-disabled="true"
      onClick={(event) => event.preventDefault()}
      title={`${label} — available in a later phase`}
    >
      {!compact && <span className={styles.dot} aria-hidden />}
      <span>{label}</span>
    </a>
  );
}