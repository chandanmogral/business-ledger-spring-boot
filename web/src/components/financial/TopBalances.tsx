import Link from "next/link";
import type { LedgerSummary } from "@/lib/financial/types";
import { paiseToBigInt } from "@/lib/money";
import { MoneyText } from "./MoneyText";
import styles from "./Overview.module.css";

/** The largest outstanding balances on each side, so the biggest exposures are one glance away. */
export function TopBalances({ ledgers, businessNames, showBusiness }: { ledgers: LedgerSummary[]; businessNames: Map<string, string>; showBusiness: boolean }) {
  return (
    <div className={styles.balancesGrid}>
      <BalanceList
        title="Who owes you the most"
        empty="No customer balances outstanding."
        tone="in"
        ledgers={ledgers.filter((l) => l.direction === "RECEIVABLE")}
        businessNames={businessNames}
        showBusiness={showBusiness}
      />
      <BalanceList
        title="Who you owe the most"
        empty="No supplier balances outstanding."
        tone="out"
        ledgers={ledgers.filter((l) => l.direction === "PAYABLE")}
        businessNames={businessNames}
        showBusiness={showBusiness}
      />
    </div>
  );
}

function BalanceList({
  title,
  empty,
  tone,
  ledgers,
  businessNames,
  showBusiness,
}: {
  title: string;
  empty: string;
  tone: "in" | "out";
  ledgers: LedgerSummary[];
  businessNames: Map<string, string>;
  showBusiness: boolean;
}) {
  const positive = ledgers
    .map((ledger) => ({ ledger, amount: paiseToBigInt(ledger.balancePaise) }))
    .filter((row) => row.amount > BigInt(0))
    .sort((a, b) => (b.amount > a.amount ? 1 : b.amount < a.amount ? -1 : 0));
  const top = positive.slice(0, 5);
  const max = top[0]?.amount ?? BigInt(1);
  const total = positive.reduce((sum, row) => sum + row.amount, BigInt(0));
  return (
    <section className={styles.panel} aria-label={title}>
      <div className={styles.panelHead}>
        <h2 className={styles.panelTitle}>{title}</h2>
        <span className={styles.panelMeta}>
          {positive.length} {positive.length === 1 ? "ledger" : "ledgers"} outstanding
        </span>
      </div>
      {top.length === 0 ? <p className={styles.panelEmpty}>{empty}</p> : null}
      <ol className={styles.balanceList}>
        {top.map(({ ledger, amount }) => {
          const width = Number((amount * BigInt(1000)) / max) / 10;
          const share = total > BigInt(0) ? Math.round(Number((amount * BigInt(1000)) / total) / 10) : 0;
          return (
            <li key={ledger.id}>
              <div className={styles.balanceRowTop}>
                <Link href={`/ledgers/${ledger.id}`} className={styles.rowLink}>
                  {ledger.displayName}
                </Link>
                <span className={styles.rowAmount}>
                  <MoneyText paise={ledger.balancePaise} />
                </span>
              </div>
              <div className={styles.balanceTrack} aria-hidden="true">
                <span className={tone === "in" ? styles.balanceFillIn : styles.balanceFillOut} style={{ width: `${Math.max(2, width)}%` }} />
              </div>
              <span className={styles.rowMeta}>
                {share}% of total{showBusiness && businessNames.get(ledger.businessId) ? ` · ${businessNames.get(ledger.businessId)}` : ""}
              </span>
            </li>
          );
        })}
      </ol>
    </section>
  );
}
