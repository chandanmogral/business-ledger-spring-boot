/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import { eventChoiceLabel } from "@/lib/financial/event-types";
import type { LedgerEntryDetail, LedgerSummary } from "@/lib/financial/types";
import { EntryReversalPanel } from "./EntryReversalPanel";
import { MoneyText } from "./MoneyText";
import styles from "./LedgerWorkspace.module.css";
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
    return <EmptyState title="No access" description="This entry is outside your selected businesses." />;
  }

  return (
    <div className={styles.page}>
      <Link className={styles.backLink} href={`/ledgers/${encodeURIComponent(ledgerId)}`}>
        ← Back to ledger
      </Link>
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading entry" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {entry && (
        <>
          <header>
            <h1 className={styles.entryHeading}>{entry.description}</h1>
            <p className={styles.entryMeta}>
              {formatDateOnly(entry.entryDate)} · {entry.entryEvent.startsWith("TRANSFER")
                ? "Transfer"
                : eventChoiceLabel(entry.entryEvent)}
              {entry.reference ? ` · Ref ${entry.reference}` : ""}
            </p>
          </header>
          <div className={styles.entryAmount}>
            <span>Amount</span>
            <strong>
              <MoneyText paise={entry.amountPaise} />
            </strong>
          </div>
          <details className={styles.accountingDetails}>
            <summary>Accounting details</summary>
            <EntryLinesTable lines={entry.lines} />
          </details>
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
              <td data-label="Line">{line.lineNumber}</td>
              <td data-label="Account">{line.accountId}</td>
              <td data-label="Debit">
                <MoneyText paise={line.debitPaise} />
              </td>
              <td data-label="Credit">
                <MoneyText paise={line.creditPaise} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
