import type { ReactNode } from "react";
import { NavLink } from "./NavLink";
import type { ShellNavItem } from "./nav-items";
import styles from "./AppShell.module.css";

type AppShellProps = {
  children: ReactNode;
  account?: ReactNode;
  scopeBar?: ReactNode;
  navItems: Array<ShellNavItem & { active?: boolean }>;
};

export function AppShell({ children, account, scopeBar, navItems }: AppShellProps) {
  return (
    <div className={styles.shell}>
      <header className={styles.header}>
        <div className={styles.brand}>
          <p className={styles.brandTitle}>Business Ledger</p>
          <p className={styles.brandSubtitle}>Signed-in workspace</p>
        </div>
        <div className={styles.headerActions}>
          {account}
          <span className={styles.phaseBadge}>Phase 3 · Shell</span>
        </div>
      </header>

      {scopeBar ? <div className={styles.scopeBar}>{scopeBar}</div> : null}

      <div className={styles.body}>
        <aside className={styles.rail} aria-label="Primary navigation">
          <p className={styles.railLabel}>Navigate</p>
          <ul className={styles.navList}>
            {navItems.map((item) => (
              <li key={item.id}>
                <NavLink label={item.label} href={item.href} active={Boolean(item.active)} />
              </li>
            ))}
          </ul>
        </aside>

        <main className={styles.main} id="main-content">
          <div className={styles.mainInner}>{children}</div>
        </main>
      </div>

      <nav className={styles.bottomNav} aria-label="Primary navigation (mobile)">
        {navItems.map((item) => (
          <NavLink key={item.id} label={item.shortLabel} href={item.href} compact active={Boolean(item.active)} />
        ))}
      </nav>
    </div>
  );
}