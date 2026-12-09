/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import { ledgerPurposeDetail } from "@/lib/financial/ledger-purpose";
import type { LedgerHistoryResponse, LedgerSummary } from "@/lib/financial/types";
import { ScopeContextBanner } from "./ScopeContextBanner";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";
import { formatDateOnly, validateDateRange } from "@/lib/dates";
import { EmptyState } from "@/components/ui/EmptyState";
import { canPostLedgerEntry, canTransfer } from "@/lib/financial/write-capabilities";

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
    return <EmptyState title="Access denied" description="This ledger is outside your selected scope." />;
  }

  return (
    <div className={styles.page}>
      <p>
        <Link className={styles.linkButton} href="/ledgers">
          ← Back to ledgers
        </Link>
      </p>
      <ScopeContextBanner />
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
          <header>
            <h1 className={styles.heading}>{ledger.displayName}</h1>
            <p className={styles.subheading}>
              {ledgerPurposeDetail(ledger.direction).label} · Balance <MoneyText paise={ledger.balancePaise} />
            </p>
            <p className={styles.subheading}>{ledgerPurposeDetail(ledger.direction).explanation}</p>
            {(canPostLedgerEntry(ledger.capabilities) || canTransfer(ledger.capabilities)) && (
              <div className={styles.actions}>
                {canPostLedgerEntry(ledger.capabilities) && (
                  <Link className={styles.linkButton} href="/new-entry">
                    Post entry
                  </Link>
                )}
                {canTransfer(ledger.capabilities) && (
                  <Link className={styles.linkButton} href="/new-entry">
                    Transfer
                  </Link>
                )}
              </div>
            )}
          </header>
          <form id="ledger-history-filters" className={styles.toolbar} onSubmit={(event) => event.preventDefault()}>
            <div className={styles.field}>
              <label htmlFor="fromDate">From date</label>
              <input id="fromDate" name="fromDate" type="date" defaultValue={fromDate} />
            </div>
            <div className={styles.field}>
              <label htmlFor="toDate">To date</label>
              <input id="toDate" name="toDate" type="date" defaultValue={toDate} />
            </div>
            <div className={styles.field}>
              <label htmlFor="entryEvent">Event type</label>
              <select id="entryEvent" name="entryEvent" defaultValue={entryEvent}>
                <option value="">All events</option>
                {EVENT_TYPES.map((event) => (
                  <option key={event} value={event}>
                    {event.replaceAll("_", " ")}
                  </option>
                ))}
              </select>
            </div>
            <button type="button" className={styles.primaryButton} onClick={applyFilters}>
              Apply filters
            </button>
          </form>
          {!history || history.entries.length === 0 ? (
            <EmptyState title="No posted entries" description="Try another date range or event type." />
          ) : (
            <>
              <div className={styles.tableWrap}>
                <table className={styles.table}>
                  <thead>
                    <tr>
                      <th scope="col">Date</th>
                      <th scope="col">Event</th>
                      <th scope="col">Description</th>
                      <th scope="col">Amount</th>
                    </tr>
                  </thead>
                  <tbody>
                    {history.entries.map((entry) => (
                      <tr key={entry.id}>
                        <td>{formatDateOnly(entry.entryDate)}</td>
                        <td>{entry.entryEvent}</td>
                        <td>
                          <Link
                            className={styles.linkButton}
                            href={`/ledgers/${ledgerId}/entries/${entry.id}`}
                          >
                            {entry.description}
                          </Link>
                        </td>
                        <td>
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
      <span>Page {page + 1}</span>
      <button type="button" className={styles.secondaryButton} disabled={!hasMore} onClick={() => go(page + 1)}>
        Next
      </button>
    </div>
  );
}