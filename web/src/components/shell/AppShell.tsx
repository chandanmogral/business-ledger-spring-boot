import type { ReactNode } from "react";
import { NavLink } from "./NavLink";
import { SHELL_NAV_ITEMS } from "./nav-items";
import styles from "./AppShell.module.css";

type AppShellProps = {
  children: ReactNode;
  account?: ReactNode;
};

export function AppShell({ children, account }: AppShellProps) {
  return (
    <div className={styles.shell}>
      <header className={styles.header}>
        <div className={styles.brand}>
          <p className={styles.brandTitle}>Business Ledger</p>
          <p className={styles.brandSubtitle}>Signed-in workspace</p>
        </div>
        <div className={styles.headerActions}>
          {account}
          <span className={styles.phaseBadge}>Phase 2 · Session</span>
        </div>
      </header>

      <div className={styles.body}>
        <aside className={styles.rail} aria-label="Primary navigation">
          <p className={styles.railLabel}>Navigate</p>
          <ul className={styles.navList}>
            {SHELL_NAV_ITEMS.map((item, index) => (
              <li key={item.id}>
                <NavLink label={item.label} href={item.href} active={index === 0} />
              </li>
            ))}
          </ul>
        </aside>

        <main className={styles.main} id="main-content">
          <div className={styles.mainInner}>{children}</div>
        </main>
      </div>

      <nav className={styles.bottomNav} aria-label="Primary navigation (mobile)">
        {SHELL_NAV_ITEMS.map((item, index) => (
          <NavLink
            key={item.id}
            label={item.shortLabel}
            href={item.href}
            compact
            active={index === 0}
          />
        ))}
      </nav>
    </div>
  );
}