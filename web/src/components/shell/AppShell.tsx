import type { ReactNode } from "react";
import { NavLink } from "./NavLink";
import { LedgerMark } from "./icons";
import type { ShellNavItem } from "./nav-items";
import styles from "./AppShell.module.css";

type AppShellProps = {
  children: ReactNode;
  account?: ReactNode;
  notifications?: ReactNode;
  scopeBar?: ReactNode;
  navItems: Array<ShellNavItem & { active?: boolean }>;
};

export function AppShell({ children, account, notifications, scopeBar, navItems }: AppShellProps) {
  const primary = navItems.filter((item) => item.group !== "secondary");
  const secondary = navItems.filter((item) => item.group === "secondary");

  return (
    <div className={styles.shell}>
      <a className={styles.skip} href="#main-content">
        Skip to content
      </a>
      <header className={styles.header}>
        <div className={styles.brand}>
          <span className={styles.mark}>
            <LedgerMark />
          </span>
          <p className={styles.brandTitle}>Business Ledger</p>
        </div>
        <div className={styles.headerActions}>
          {notifications}
          {account}
        </div>
      </header>

      {scopeBar ? <div className={styles.scopeBar}>{scopeBar}</div> : null}

      <div className={styles.body}>
        <aside className={styles.rail} aria-label="Primary navigation">
          <ul className={styles.navList}>
            {primary.map((item) => (
              <li key={item.id}>
                <NavLink
                  id={item.id}
                  label={item.label}
                  href={item.href}
                  active={Boolean(item.active)}
                  emphasis={item.emphasis}
                />
              </li>
            ))}
          </ul>
          {secondary.length > 0 ? (
            <ul className={styles.navSecondary}>
              {secondary.map((item) => (
                <li key={item.id}>
                  <NavLink id={item.id} label={item.label} href={item.href} active={Boolean(item.active)} />
                </li>
              ))}
            </ul>
          ) : null}
        </aside>

        <main className={styles.main} id="main-content">
          <div className={styles.mainInner}>{children}</div>
        </main>
      </div>

      <nav className={styles.bottomNav} aria-label="Primary navigation">
        {navItems.map((item) => (
          <NavLink
            key={item.id}
            id={item.id}
            label={item.shortLabel}
            href={item.href}
            compact
            active={Boolean(item.active)}
            emphasis={item.emphasis}
          />
        ))}
      </nav>
    </div>
  );
}
