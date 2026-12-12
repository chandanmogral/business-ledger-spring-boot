/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import { eventChoiceLabel } from "@/lib/financial/event-types";
import { ledgerPurposeTag } from "@/lib/financial/ledger-purpose";
import type { LedgerHistoryResponse, LedgerSummary } from "@/lib/financial/types";
import { MoneyText } from "./MoneyText";
import styles from "./LedgerWorkspace.module.css";
import { formatDateOnly, validateDateRange } from "@/lib/dates";
import { EmptyState } from "@/components/ui/EmptyState";
import { canPostLedgerEntry, canTransfer } from "@/lib/financial/write-capabilities";
import { PendingSubmissionsTable } from "./PendingSubmissionsTable";

const EVENT_TYPES = [
  "OPENING",
  "INVOICE",
  "RECEIPT",
  "CREDIT_NOTE",
  "BILL",
  "PAYMENT",
  "DEBIT_NOTE",
  "TRANSFER_OUT",
  "TRANSFER_IN",
] as const;

type Props = {
  ledgerId: string;
};

export function LedgerDetailWorkspace({ ledgerId }: Props) {
  const { organizationId, businessIds, scopeStatus } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const searchParams = useSearchParams();
  const router = useRouter();

  const page = Math.max(0, Number(searchParams.get("page") ?? "0") || 0);
  const fromDate = searchParams.get("fromDate") ?? "";
  const toDate = searchParams.get("toDate") ?? "";
  const entryEvent = searchParams.get("entryEvent") ?? "";

  const [ledger, setLedger] = useState<LedgerSummary | null>(null);
  const [history, setHistory] = useState<LedgerHistoryResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [filterError, setFilterError] = useState<string | null>(null);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setLedger(null);
      setHistory(null);
      setLoading(scopeStatus === "loading");
      return;
    }
    if (fromDate && toDate) {
      const validation = validateDateRange(fromDate, toDate);
      if (validation) {
        setFilterError(validation);
        setLoading(false);
        return;
      }
    }
    setFilterError(null);
    let cancelled = false;
    setLoading(true);
    setError(null);
    setLedger(null);
    setHistory(null);
    void (async () => {
      const detail = await fetchFinancialJson<LedgerSummary>(`/api/bff/financial/ledgers/${ledgerId}`, scope);
      if (cancelled) return;
      if (!detail.ok) {
        setError(detail.status === 403 ? "You do not have access to this ledger." : "Could not load ledger.");
        setLoading(false);
        return;
      }
      setLedger(detail.data);
      const params = new URLSearchParams({ page: String(page), size: "20" });
      if (fromDate) params.set("fromDate", fromDate);
      if (toDate) params.set("toDate", toDate);
      if (entryEvent) params.set("entryEvent", entryEvent);
      const historyResult = await fetchFinancialJson<LedgerHistoryResponse>(
        `/api/bff/financial/ledgers/${ledgerId}/entries?${params.toString()}`,
        scope,
      );
      if (cancelled) return;
      if (!historyResult.ok) {
        setError("Could not load ledger history.");
      } else {
        setHistory(historyResult.data);
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [scope, scopeStatus, organizationId, ledgerId, page, fromDate, toDate, entryEvent]);

  function applyFilters() {
    const form = document.getElementById("ledger-history-filters") as HTMLFormElement | null;
    if (!form) return;
    const data = new FormData(form);
    const next = new URLSearchParams();
    const from = String(data.get("fromDate") ?? "");
    const to = String(data.get("toDate") ?? "");
    const event = String(data.get("entryEvent") ?? "");
    if (from) next.set("fromDate", from);
    if (to) next.set("toDate", to);
    if (event) next.set("entryEvent", event);
    router.replace(`/ledgers/${ledgerId}?${next.toString()}`);
  }

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No access" description="This ledger is outside your selected businesses." />;
  }

  return (
    <div className={styles.page}>
      <Link className={styles.backLink} href="/ledgers">← All ledgers</Link>
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading ledger" />}
      {filterError && (
        <div className={styles.errorBox} role="alert">
          <p>{filterError}</p>
        </div>
      )}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {!loading && !error && ledger && (
        <>
          <header className={styles.detailHeader}>
            <div className={styles.detailIdentity}>
              <h1 className={styles.heading}>{ledger.displayName}</h1>
              <span className={styles.purposeTag}>{ledgerPurposeTag(ledger.direction)}</span>
            </div>
            <div className={styles.balanceSummary}>
              <span>Balance</span>
              <strong><MoneyText paise={ledger.balancePaise} /></strong>
            </div>
            {(canPostLedgerEntry(ledger.capabilities) || canTransfer(ledger.capabilities)) && (
              <div className={styles.actions}>
                {canPostLedgerEntry(ledger.capabilities) && (
                  <Link className={styles.primaryButton} href="/new-entry">
                    Add entry
                  </Link>
                )}
                {canTransfer(ledger.capabilities) && (
                  <Link className={styles.secondaryButton} href="/new-entry">
                    Transfer
                  </Link>
                )}
              </div>
            )}
          </header>
          <form id="ledger-history-filters" className={styles.filters} onSubmit={(event) => event.preventDefault()}>
            <div className={styles.field}>
              <label htmlFor="fromDate">From</label>
              <input id="fromDate" name="fromDate" type="date" defaultValue={fromDate} />
            </div>
            <div className={styles.field}>
              <label htmlFor="toDate">To</label>
              <input id="toDate" name="toDate" type="date" defaultValue={toDate} />
            </div>
            <div className={styles.field}>
              <label htmlFor="entryEvent">Activity</label>
              <select id="entryEvent" name="entryEvent" defaultValue={entryEvent}>
                <option value="">All activity</option>
                {EVENT_TYPES.map((event) => (
                  <option key={event} value={event}>
                    {event.startsWith("TRANSFER") ? `Transfer ${event.endsWith("IN") ? "in" : "out"}` : eventChoiceLabel(event)}
                  </option>
                ))}
              </select>
            </div>
            <button type="button" className={styles.primaryButton} onClick={applyFilters}>
              Apply
            </button>
          </form>
          <PendingSubmissionsTable ledgerId={ledgerId} scope={scope} />
          <h2 className={styles.sectionTitle}>Transactions</h2>
          {!history || history.entries.length === 0 ? (
            <EmptyState title="No transactions" description="Try another date range or activity." />
          ) : (
            <>
              <div className={styles.tableWrap}>
                <table className={styles.table}>
                  <thead>
                    <tr>
                      <th scope="col">Date</th>
                      <th scope="col">Activity</th>
                      <th scope="col">Note</th>
                      <th scope="col">Amount</th>
                    </tr>
                  </thead>
                  <tbody>
                    {history.entries.map((entry) => (
                      <tr key={entry.id}>
                        <td data-label="Date">{formatDateOnly(entry.entryDate)}</td>
                        <td data-label="Activity">
                          {entry.entryEvent.startsWith("TRANSFER") ? "Transfer" : eventChoiceLabel(entry.entryEvent)}
                        </td>
                        <td data-label="Note">
                          <Link
                            className={styles.linkButton}
                            href={`/ledgers/${ledgerId}/entries/${entry.id}`}
                          >
                            {entry.description}
                          </Link>
                        </td>
                        <td data-label="Amount" className={styles.amount}>
                          <MoneyText paise={entry.amountPaise} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
              <HistoryPagination
                page={page}
                hasMore={history.entries.length >= history.size}
                ledgerId={ledgerId}
                searchParams={searchParams}
              />
            </>
          )}
        </>
      )}
    </div>
  );
}

function HistoryPagination({
  page,
  hasMore,
  ledgerId,
  searchParams,
}: {
  page: number;
  hasMore: boolean;
  ledgerId: string;
  searchParams: ReturnType<typeof useSearchParams>;
}) {
  const router = useRouter();

  function go(nextPage: number) {
    const params = new URLSearchParams(searchParams.toString());
    if (nextPage > 0) {
      params.set("page", String(nextPage));
    } else {
      params.delete("page");
    }
    router.replace(`/ledgers/${ledgerId}?${params.toString()}`);
  }

  return (
    <div className={styles.pagination}>
      <button type="button" className={styles.secondaryButton} disabled={page === 0} onClick={() => go(page - 1)}>
        Previous
      </button>
      <span>{page + 1}</span>
      <button type="button" className={styles.secondaryButton} disabled={!hasMore} onClick={() => go(page + 1)}>
        Next
      </button>
    </div>
  );
}
