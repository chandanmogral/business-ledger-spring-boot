/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import type { LedgerEntryDetail, LedgerSummary } from "@/lib/financial/types";
import { EntryReversalPanel } from "./EntryReversalPanel";
import { ScopeContextBanner } from "./ScopeContextBanner";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";
import { formatDateOnly } from "@/lib/dates";
import { EmptyState } from "@/components/ui/EmptyState";

type Props = {
  ledgerId: string;
  entryId: string;
};

export function EntryDetailWorkspace({ ledgerId, entryId }: Props) {
  const { organizationId, businessIds, scopeStatus } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const [entry, setEntry] = useState<LedgerEntryDetail | null>(null);
  const [ledger, setLedger] = useState<LedgerSummary | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setEntry(null);
      setLoading(scopeStatus === "loading");
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    void (async () => {
      const result = await fetchFinancialJson<LedgerEntryDetail>(
        `/api/bff/financial/ledgers/${ledgerId}/entries/${entryId}`,
        scope,
      );
      if (cancelled) return;
      if (!result.ok) {
        setError(result.status === 403 ? "You do not have access to this entry." : "Could not load entry.");
      } else {
        setEntry(result.data);
        const ledgerResult = await fetchFinancialJson<LedgerSummary>(`/api/bff/financial/ledgers/${ledgerId}`, scope);
        if (!cancelled && ledgerResult.ok) {
          setLedger(ledgerResult.data);
        }
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [scope, scopeStatus, organizationId, ledgerId, entryId]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="This entry is outside your selected scope." />;
  }

  return (
    <div className={styles.page}>
      <p>
        <Link className={styles.linkButton} href={`/ledgers/${ledgerId}`}>
          ← Back to ledger history
        </Link>
      </p>
      <ScopeContextBanner />
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading entry" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {entry && (
        <>
          <header>
            <h1 className={styles.heading}>{entry.description}</h1>
            <p className={styles.subheading}>
              {formatDateOnly(entry.entryDate)} · {entry.entryEvent}
              {entry.reference ? ` · Ref ${entry.reference}` : ""}
            </p>
          </header>
          <p>
            Amount: <MoneyText paise={entry.amountPaise} />
          </p>
          <EntryLinesTable lines={entry.lines} />
          {ledger && <EntryReversalPanel ledgerId={ledgerId} entry={entry} ledgerCapabilities={ledger.capabilities} scope={scope} />}
        </>
      )}
    </div>
  );
}

function EntryLinesTable({
  lines,
}: {
  lines: Array<{ lineNumber: number; accountId: string; debitPaise: string; creditPaise: string }>;
}) {
  return (
    <div className={styles.tableWrap}>
      <table className={styles.table}>
        <thead>
          <tr>
            <th scope="col">Line</th>
            <th scope="col">Account</th>
            <th scope="col">Debit</th>
            <th scope="col">Credit</th>
          </tr>
        </thead>
        <tbody>
          {lines.map((line) => (
            <tr key={line.lineNumber}>
              <td>{line.lineNumber}</td>
              <td>{line.accountId}</td>
              <td>
                <MoneyText paise={line.debitPaise} />
              </td>
              <td>
                <MoneyText paise={line.creditPaise} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}