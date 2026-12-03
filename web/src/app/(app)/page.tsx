import { EmptyState } from "@/components/ui/EmptyState";
import styles from "./home.module.css";

export default function HomePage() {
  return (
    <>
      <header className={styles.hero}>
        <h1 className={styles.heroTitle}>Overview</h1>
        <p className={styles.heroLead}>
          Signed in with a passkey. Use the scope selectors above to narrow organizations and assigned businesses.
        </p>
      </header>

      <div className={styles.grid}>
        <EmptyState
          title="Balances"
          description="Organization and ledger totals will appear when read-only financial views are implemented."
        />
        <EmptyState
          title="Recent activity"
          description="Posted entries and attention items will list here after access-aware navigation is wired."
        />
        <EmptyState
          title="Business scope"
          description="Business scope comes from the server access-context API and is revalidated on every scope change."
        />
        <EmptyState
          title="Reports & exports"
          description="Search, filters, and CSV exports are planned for a later phase of the web roadmap."
        />
      </div>
    </>
  );
}