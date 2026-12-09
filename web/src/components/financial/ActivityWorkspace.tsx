/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState, type FormEvent } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson, fetchLedgerList } from "@/lib/client/financial-fetch";
import type { EntrySearchResponse, LedgerSummary } from "@/lib/financial/types";
import {
  DEFAULT_PAGE_SIZE,
  ENTRY_SEARCH_MIN_QUERY,
  parseActivityFilters,
  validateActivityFilters,
} from "@/lib/financial/activity-filters";
import { ScopeContextBanner } from "./ScopeContextBanner";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";
import { formatDateOnly, todayIsoDateOnly } from "@/lib/dates";
import { EmptyState } from "@/components/ui/EmptyState";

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

export function ActivityWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const searchParams = useSearchParams();
  const router = useRouter();
  const query = searchParams.toString();
  const filters = useMemo(() => parseActivityFilters(new URLSearchParams(query)), [query]);

  const [ledgers, setLedgers] = useState<LedgerSummary[]>([]);
  const [result, setResult] = useState<EntrySearchResponse | null>(null);
  const [validationError, setValidationError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const isOrgAdmin = useMemo(() => {
    const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
    return org?.orgRole === "ORG_ADMIN";
  }, [accessContext.organizations, organizationId]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setLedgers([]);
      setResult(null);
      return;
    }
    void fetchLedgerList<LedgerSummary[]>(scope).then((response) => {
      if (response.ok) {
        setLedgers(response.data);
      }
    });
  }, [scope, scopeStatus, organizationId]);

  const { fromDate, toDate, ledgerId, entryEvent, q, page, size } = filters;

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setResult(null);
      setLoading(scopeStatus === "loading");
      return;
    }
    const validation = validateActivityFilters(filters);
    if (validation) {
      setValidationError(validation);
      setResult(null);
      setLoading(false);
      return;
    }
    setValidationError(null);
    let cancelled = false;
    setLoading(true);
    setError(null);
    const timer = window.setTimeout(() => {
      void (async () => {
        const params = new URLSearchParams();
        if (fromDate) params.set("fromDate", fromDate);
        if (toDate) params.set("toDate", toDate);
        if (ledgerId) params.set("ledgerId", ledgerId);
        if (entryEvent) params.set("entryEvent", entryEvent);
        if (q) params.set("q", q);
        params.set("page", String(page));
        params.set("size", String(size));
        const response = await fetchFinancialJson<EntrySearchResponse>(
          `/api/bff/financial/reports/entries?${params.toString()}`,
          scope,
        );
        if (cancelled) return;
        if (!response.ok) {
          setResult(null);
          setError(response.status === 403 ? "Search not permitted for this scope." : "Search failed.");
        } else {
          setResult(response.data);
        }
        setLoading(false);
      })();
    }, q ? 400 : 0);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [entryEvent, filters, fromDate, ledgerId, organizationId, page, q, scope, scopeStatus, size, toDate]);

  function submitFilters(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formData = new FormData(event.currentTarget);
    const params = new URLSearchParams(searchParams.toString());
    const fromDate = String(formData.get("fromDate") ?? "");
    const toDate = String(formData.get("toDate") ?? "");
    const ledgerId = String(formData.get("ledgerId") ?? "");
    const entryEvent = String(formData.get("entryEvent") ?? "");
    const q = String(formData.get("q") ?? "").trim();
    params.delete("page");
    if (fromDate) params.set("fromDate", fromDate); else params.delete("fromDate");
    if (toDate) params.set("toDate", toDate); else params.delete("toDate");
    if (ledgerId) params.set("ledgerId", ledgerId); else params.delete("ledgerId");
    if (entryEvent) params.set("entryEvent", entryEvent); else params.delete("entryEvent");
    if (q.length >= ENTRY_SEARCH_MIN_QUERY) params.set("q", q);
    else params.delete("q");
    router.replace(`/activity?${params.toString()}`);
  }

  const defaultTo = todayIsoDateOnly();
  const defaultFrom = (() => {
    const date = new Date();
    date.setDate(date.getDate() - 30);
    return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
  })();

  useEffect(() => {
    if (scopeStatus !== "ok") {
      return;
    }
    if (!filters.fromDate || !filters.toDate) {
      const params = new URLSearchParams(query);
      params.set("fromDate", filters.fromDate || defaultFrom);
      params.set("toDate", filters.toDate || defaultTo);
      router.replace(`/activity?${params.toString()}`);
    }
  }, [scopeStatus, filters.fromDate, filters.toDate, defaultFrom, defaultTo, router, query]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization and businesses you are assigned to." />;
  }

  return (
    <div className={styles.page}>
      <header>
        <h1 className={styles.heading}>Activity</h1>
        <p className={styles.subheading}>
          Search posted entries in your scope. Organization-wide activity summary is available only to organization
          admins.
        </p>
      </header>
      <ScopeContextBanner />
      <form className={styles.toolbar} onSubmit={submitFilters}>
        <div className={styles.field}>
          <label htmlFor="fromDate">From date</label>
          <input id="fromDate" name="fromDate" type="date" defaultValue={filters.fromDate || defaultFrom} />
        </div>
        <div className={styles.field}>
          <label htmlFor="toDate">To date</label>
          <input id="toDate" name="toDate" type="date" defaultValue={filters.toDate || defaultTo} />
        </div>
        <div className={styles.field}>
          <label htmlFor="ledgerId">Ledger</label>
          <select id="ledgerId" name="ledgerId" defaultValue={filters.ledgerId}>
            <option value="">All visible ledgers</option>
            {ledgers.map((ledger) => (
              <option key={ledger.id} value={ledger.id}>
                {ledger.displayName}
              </option>
            ))}
          </select>
        </div>
        <div className={styles.field}>
          <label htmlFor="entryEvent">Event</label>
          <select id="entryEvent" name="entryEvent" defaultValue={filters.entryEvent}>
            <option value="">All events</option>
            {EVENT_TYPES.map((event) => (
              <option key={event} value={event}>
                {event.replaceAll("_", " ")}
              </option>
            ))}
          </select>
        </div>
        <div className={styles.field}>
          <label htmlFor="q">Reference or description</label>
          <input
            id="q"
            name="q"
            type="search"
            key={filters.q}
            defaultValue={filters.q}
            placeholder={`At least ${ENTRY_SEARCH_MIN_QUERY} characters`}
          />
        </div>
        <button type="submit" className={styles.primaryButton}>
          Search
        </button>
      </form>
      {validationError && (
        <div className={styles.errorBox} role="alert">
          <p>{validationError}</p>
        </div>
      )}
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading search results" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {result && (
        <>
          <p className={styles.subheading}>
            {result.totalCount} matches · page {result.page + 1} · {DEFAULT_PAGE_SIZE} per page
            {isOrgAdmin ? " · Org-wide summary available via ledger filters" : ""}
          </p>
          {result.entries.length === 0 ? (
            <EmptyState title="No entries found" description="Adjust filters and try again." />
          ) : (
            <SearchResultsTable result={result} />
          )}
          <SearchPagination filters={filters} totalCount={result.totalCount} searchParams={searchParams} />
        </>
      )}
    </div>
  );
}

function SearchResultsTable({ result }: { result: EntrySearchResponse }) {
  return (
    <div className={styles.tableWrap}>
      <table className={`${styles.table} ${styles.stack}`}>
        <thead>
          <tr>
            <th scope="col">Date</th>
            <th scope="col">Ledger</th>
            <th scope="col">Event</th>
            <th scope="col">Description</th>
            <th scope="col" className={styles.numeric}>Amount</th>
          </tr>
        </thead>
        <tbody>
          {result.entries.map((entry) => (
            <tr key={entry.entryId}>
              <td data-label="Date">{formatDateOnly(entry.entryDate)}</td>
              <td data-label="Ledger">{entry.ledgerId}</td>
              <td data-label="Event">{entry.entryEvent}</td>
              <td data-label="Description">
                <Link className={styles.linkButton} href={`/ledgers/${entry.ledgerId}/entries/${entry.entryId}`}>
                  {entry.description}
                </Link>
              </td>
              <td data-label="Amount" className={styles.numeric}>
                <MoneyText paise={entry.amountPaise} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function SearchPagination({
  filters,
  totalCount,
  searchParams,
}: {
  filters: ReturnType<typeof parseActivityFilters>;
  totalCount: number;
  searchParams: ReturnType<typeof useSearchParams>;
}) {
  const router = useRouter();
  const maxPage = Math.max(0, Math.ceil(totalCount / filters.size) - 1);

  function go(page: number) {
    const params = new URLSearchParams(searchParams.toString());
    if (page > 0) params.set("page", String(page));
    else params.delete("page");
    router.replace(`/activity?${params.toString()}`);
  }

  return (
    <div className={styles.pagination}>
      <button type="button" className={styles.secondaryButton} disabled={filters.page === 0} onClick={() => go(filters.page - 1)}>
        Previous
      </button>
      <span>
        Page {filters.page + 1} of {maxPage + 1}
      </span>
      <button
        type="button"
        className={styles.secondaryButton}
        disabled={filters.page >= maxPage}
        onClick={() => go(filters.page + 1)}
      >
        Next
      </button>
    </div>
  );
}