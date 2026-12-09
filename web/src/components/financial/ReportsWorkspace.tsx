/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed report fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState, type FormEvent } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { EmptyState } from "@/components/ui/EmptyState";
import { fetchFinancialJson, fetchLedgerList } from "@/lib/client/financial-fetch";
import { createReportExport, exportDownloadPath } from "@/lib/client/report-export-client";
import {
  DEFAULT_PAGE_SIZE,
  ENTRY_SEARCH_MIN_QUERY,
  parseActivityFilters,
  validateActivityFilters,
} from "@/lib/financial/activity-filters";
import type { ActivityResponse, DateSemanticsResponse, EntrySearchResponse, LedgerSummary, OverviewResponse } from "@/lib/financial/types";
import {
  beginExportCreate,
  clearExportCreatesForOtherSessions,
  confirmExportCreate,
  discardExportCreate,
  loadExportCreate,
  type ExportAttemptScope,
  type PendingExportCreate,
} from "@/lib/reports/export-attempt";
import {
  EXPORT_ENTRY_EVENTS,
  exportPollShouldContinue,
  nextExportPollDelayMs,
  type CsvExportType,
  type ExportCreateBody,
  type ExportJob,
} from "@/lib/reports/export-contract";
import { todayIsoDateOnly } from "@/lib/dates";
import { MoneyText } from "./MoneyText";
import { ScopeContextBanner } from "./ScopeContextBanner";
import styles from "./FinancialLayout.module.css";

const TABS = ["Overview", "Activity", "Search", "Export"] as const;
type Tab = (typeof TABS)[number];

export function ReportsWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const searchParams = useSearchParams();
  const router = useRouter();
  const filters = parseActivityFilters(searchParams);
  const tab = (TABS.find((item) => item.toLowerCase() === (searchParams.get("tab") ?? "overview").toLowerCase()) ??
    "Overview") as Tab;

  const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
  const isOrgAdmin = org?.orgRole === "ORG_ADMIN";
  const businessNames = useMemo(() => {
    if (!org) return new Map<string, string>();
    return new Map(org.businesses.map((business) => [business.businessId, business.name]));
  }, [org]);

  const [ledgers, setLedgers] = useState<LedgerSummary[]>([]);
  const [overview, setOverview] = useState<OverviewResponse | null>(null);
  const [semantics, setSemantics] = useState<DateSemanticsResponse | null>(null);
  const [activity, setActivity] = useState<ActivityResponse | null>(null);
  const [search, setSearch] = useState<EntrySearchResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [exportType, setExportType] = useState<CsvExportType>("OVERVIEW");
  const [job, setJob] = useState<ExportJob | null>(null);
  const [exportMessage, setExportMessage] = useState<string | null>(null);
  const [exporting, setExporting] = useState(false);
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [savedAttempt, setSavedAttempt] = useState<PendingExportCreate | null>(null);

  function selectTab(next: Tab) {
    const params = new URLSearchParams(searchParams.toString());
    params.set("tab", next.toLowerCase());
    router.replace(`/reports?${params.toString()}`);
  }

  useEffect(() => {
    void fetch("/api/bff/session", { credentials: "same-origin", cache: "no-store" })
      .then(async (response) => (response.ok ? response.json() : null))
      .then((body: { authenticated?: boolean; sessionId?: string } | null) => {
        if (body?.authenticated && body.sessionId) {
          clearExportCreatesForOtherSessions(window.sessionStorage, body.sessionId);
          setSessionId(body.sessionId);
        }
      });
  }, []);

  useEffect(() => {
    if (!sessionId || !organizationId) {
      return;
    }
    setSavedAttempt(loadExportCreate(window.sessionStorage, sessionId, organizationId));
  }, [organizationId, sessionId]);

  useEffect(() => {
    if (scopeStatus !== "ok") {
      return;
    }
    if (filters.fromDate && filters.toDate) {
      return;
    }
    const params = new URLSearchParams(searchParams.toString());
    const to = todayIsoDateOnly();
    const fromDate = new Date();
    fromDate.setDate(fromDate.getDate() - 30);
    const from = `${fromDate.getFullYear()}-${String(fromDate.getMonth() + 1).padStart(2, "0")}-${String(fromDate.getDate()).padStart(2, "0")}`;
    if (!filters.fromDate) params.set("fromDate", from);
    if (!filters.toDate) params.set("toDate", to);
    if (!params.get("tab")) params.set("tab", "overview");
    router.replace(`/reports?${params.toString()}`);
  }, [filters.fromDate, filters.toDate, router, scopeStatus, searchParams]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setLoading(scopeStatus === "loading");
      setOverview(null);
      setLedgers([]);
      setSemantics(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    void (async () => {
      const [overviewResult, semanticsResult, ledgerResult] = await Promise.all([
        fetchFinancialJson<OverviewResponse>("/api/bff/financial/overview", scope),
        fetchFinancialJson<DateSemanticsResponse>("/api/bff/financial/reports/date-semantics", scope),
        fetchLedgerList<LedgerSummary[]>(scope),
      ]);
      if (cancelled) return;
      if (!overviewResult.ok) {
        setError(overviewResult.status === 403 ? "You do not have access to reports in this scope." : "Could not load reports.");
        setOverview(null);
      } else {
        setOverview(overviewResult.data);
      }
      if (semanticsResult.ok) setSemantics(semanticsResult.data);
      if (ledgerResult.ok) setLedgers(ledgerResult.data);
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [organizationId, scope, scopeStatus]);

  useEffect(() => {
    if (tab !== "Activity" || scopeStatus !== "ok" || !organizationId || !filters.fromDate || !filters.toDate) {
      return;
    }
    let cancelled = false;
    setActivity(null);
    const ledgerId = filters.ledgerId;
    const path = ledgerId
      ? `/api/bff/financial/reports/ledgers/${ledgerId}/activity?fromDate=${filters.fromDate}&toDate=${filters.toDate}${filters.entryEvent ? `&entryEvent=${encodeURIComponent(filters.entryEvent)}` : ""}`
      : `/api/bff/financial/reports/activity?fromDate=${filters.fromDate}&toDate=${filters.toDate}`;
    if (!ledgerId && !isOrgAdmin) {
      setError("Choose a ledger. Organization activity is available to organization admins.");
      return;
    }
    void fetchFinancialJson<ActivityResponse>(path, scope).then((result) => {
      if (cancelled) return;
      if (!result.ok) {
        setError(result.status === 403 ? "Activity is not available for this scope." : "Could not load activity.");
        return;
      }
      setError(null);
      setActivity(result.data);
    });
    return () => {
      cancelled = true;
    };
  }, [filters.entryEvent, filters.fromDate, filters.ledgerId, filters.toDate, isOrgAdmin, organizationId, scope, scopeStatus, tab]);

  useEffect(() => {
    if (tab !== "Search" || scopeStatus !== "ok" || !organizationId) {
      return;
    }
    const validation = validateActivityFilters({
      entryEvent: filters.entryEvent,
      fromDate: filters.fromDate,
      ledgerId: filters.ledgerId,
      page: filters.page,
      q: filters.q,
      size: filters.size,
      toDate: filters.toDate,
    });
    if (validation) {
      setError(validation);
      setSearch(null);
      return;
    }
    let cancelled = false;
    const timer = window.setTimeout(() => {
      const params = new URLSearchParams();
      if (filters.fromDate) params.set("fromDate", filters.fromDate);
      if (filters.toDate) params.set("toDate", filters.toDate);
      if (filters.ledgerId) params.set("ledgerId", filters.ledgerId);
      if (filters.entryEvent) params.set("entryEvent", filters.entryEvent);
      if (filters.q) params.set("q", filters.q);
      params.set("page", String(filters.page));
      params.set("size", String(filters.size || DEFAULT_PAGE_SIZE));
      void fetchFinancialJson<EntrySearchResponse>(`/api/bff/financial/reports/entries?${params.toString()}`, scope).then(
        (result) => {
          if (cancelled) return;
          if (!result.ok) {
            setError(result.status === 403 ? "Search is not permitted for this scope." : "Search failed.");
            setSearch(null);
            return;
          }
          setError(null);
          setSearch(result.data);
        },
      );
    }, filters.q ? 400 : 0);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [
    filters.entryEvent,
    filters.fromDate,
    filters.ledgerId,
    filters.page,
    filters.q,
    filters.size,
    filters.toDate,
    organizationId,
    scope,
    scopeStatus,
    tab,
  ]);

  useEffect(() => {
    if (!job || !exportPollShouldContinue(job.status) || !organizationId) {
      return;
    }
    let cancelled = false;
    let delay = 2000;
    let timer = 0;
    const poll = () => {
      timer = window.setTimeout(() => {
        void fetchFinancialJson<ExportJob>(`/api/bff/financial/reports/exports/${job.id}`, scope).then((result) => {
          if (cancelled) return;
          if (!result.ok) {
            setExportMessage(
              result.status === 403
                ? "This export is no longer available for your current access."
                : "Could not refresh export status.",
            );
            return;
          }
          setJob(result.data);
          if (exportPollShouldContinue(result.data.status)) {
            delay = nextExportPollDelayMs(delay);
            poll();
          }
        });
      }, delay);
    };
    poll();
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [job, organizationId, scope]);

  function applyFilters(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formData = new FormData(event.currentTarget);
    const params = new URLSearchParams(searchParams.toString());
    params.set("tab", tab.toLowerCase());
    params.delete("page");
    for (const key of ["fromDate", "toDate", "ledgerId", "entryEvent", "q"] as const) {
      const value = String(formData.get(key) ?? "").trim();
      if (key === "q" && value.length < ENTRY_SEARCH_MIN_QUERY) {
        params.delete("q");
        continue;
      }
      if (value) params.set(key, value);
      else params.delete(key);
    }
    router.replace(`/reports?${params.toString()}`);
  }

  function goToPage(page: number) {
    const params = new URLSearchParams(searchParams.toString());
    params.set("tab", "search");
    params.set("page", String(page));
    router.replace(`/reports?${params.toString()}`);
  }

  function exportScope(): ExportAttemptScope | null {
    if (!sessionId || !organizationId) {
      return null;
    }
    return { sessionId, organizationId, businessIds };
  }

  function exportBody(): ExportCreateBody {
    const parameters: ExportCreateBody["parameters"] = {};
    if (filters.fromDate) parameters.fromDate = filters.fromDate;
    if (filters.toDate) parameters.toDate = filters.toDate;
    if (filters.ledgerId && (exportType === "LEDGER_ACTIVITY" || exportType === "ENTRY_SEARCH")) {
      parameters.ledgerId = filters.ledgerId;
    }
    if (filters.entryEvent && exportType !== "OVERVIEW") parameters.entryEvent = filters.entryEvent;
    if (filters.q.trim().length >= 2 && exportType === "ENTRY_SEARCH") parameters.textQuery = filters.q.trim();
    if (businessIds.length > 0) parameters.businessIds = [...businessIds].sort();
    return { reportType: exportType, format: "CSV", parameters };
  }

  async function sendExport(attemptScope: ExportAttemptScope, body: ExportCreateBody, idempotencyKey: string) {
    setExporting(true);
    setExportMessage(null);
    const result = await createReportExport(
      { organizationId: attemptScope.organizationId, businessIds: attemptScope.businessIds },
      body,
      idempotencyKey,
    );
    setExporting(false);
    if (!result.ok) {
      setSavedAttempt(loadExportCreate(window.sessionStorage, attemptScope.sessionId, attemptScope.organizationId));
      setExportMessage(
        result.status === 0 || result.status === 502 || result.status === 503 || result.status === 504
          ? "The export request may have been accepted. Retry uses the same request and will not start a second job."
          : result.status === 409
            ? "This export key does not match the original request. Retry the same export, or discard it to start over."
            : result.status === 403
              ? "You cannot export this report for the current scope."
              : "Could not create the export.",
      );
      return;
    }
    confirmExportCreate(window.sessionStorage, attemptScope, idempotencyKey);
    setSavedAttempt(null);
    setJob(result.data);
    setExportMessage("Export requested. Status updates while this page stays open.");
  }

  async function submitExport() {
    if (exporting || !organizationId) return;
    const attemptScope = exportScope();
    if (!attemptScope) {
      setExportMessage("Sign in again before creating an export.");
      return;
    }
    const body = exportBody();
    const started = beginExportCreate(window.sessionStorage, attemptScope, body);
    setSavedAttempt(started.attempt);
    if (!started.ok) {
      setExportMessage("An export request is still waiting. Retry that saved request, or discard it before starting a different one.");
      return;
    }
    await sendExport(attemptScope, started.attempt.body, started.attempt.idempotencyKey);
  }

  async function retrySavedExport() {
    if (exporting || !savedAttempt || !sessionId) return;
    await sendExport(
      {
        sessionId,
        organizationId: savedAttempt.organizationId,
        businessIds: savedAttempt.businessIds,
      },
      savedAttempt.body,
      savedAttempt.idempotencyKey,
    );
  }

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No report access" description="Choose an organization and businesses you can read." />;
  }

  const narrowed = businessIds.length > 0;

  return (
    <div className={styles.page}>
      <header>
        <h1 className={styles.heading}>Reports</h1>
        <p className={styles.subheading}>
          Balances and activity for the selected scope. Amounts are rupees from exact paise. Date filters use inclusive
          entry dates{semantics ? ` in ${semantics.organizationTimezone}` : ""}.
        </p>
      </header>
      <ScopeContextBanner />
      {semantics && (
        <p className={styles.contextBanner}>
          Organization timezone: <strong>{semantics.organizationTimezone}</strong>. {semantics.entryDateFieldMeaning}{" "}
          Filters do not convert posting timestamps.
        </p>
      )}
      <div className={styles.actions} role="tablist" aria-label="Report sections">
        {TABS.map((label) => (
          <button
            key={label}
            type="button"
            role="tab"
            aria-selected={tab === label}
            className={tab === label ? styles.primaryButton : styles.secondaryButton}
            onClick={() => selectTab(label)}
          >
            {label}
          </button>
        ))}
      </div>
      {loading && tab === "Overview" && <div className={styles.skeleton} aria-busy="true" aria-label="Loading reports" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {tab === "Overview" && !loading && overview && (
        <section aria-labelledby="report-overview-heading">
          <h2 id="report-overview-heading" className={styles.heading}>
            Authorized balances
          </h2>
          <p className={styles.subheading}>
            {narrowed
              ? "Totals include only the businesses selected in this session."
              : "Totals include every business and ledger you can currently read."}
          </p>
          <p>
            Organization total <MoneyText paise={overview.totalBalancePaise} />
          </p>
          {overview.ledgers.length === 0 ? (
            <EmptyState title="No balances" description="There are no ledgers in this scope, or none have been set up." />
          ) : (
            <div className={styles.tableWrap}>
              <table className={`${styles.table} ${styles.stack}`}>
                <thead>
                  <tr>
                    <th scope="col">Ledger</th>
                    <th scope="col">Business</th>
                    <th scope="col" className={styles.numeric}>Balance</th>
                  </tr>
                </thead>
                <tbody>
                  {overview.ledgers.map((ledger) => (
                    <tr key={ledger.ledgerId}>
                      <td data-label="Ledger">
                        <Link className={styles.linkButton} href={`/ledgers/${ledger.ledgerId}`}>{ledger.displayName}</Link>
                      </td>
                      <td data-label="Business">{businessNames.get(ledger.businessId) ?? "Selected business"}</td>
                      <td data-label="Balance" className={styles.numeric}>
                        <MoneyText paise={ledger.balancePaise} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
      )}
      {(tab === "Activity" || tab === "Search" || tab === "Export") && (
        <form className={styles.toolbar} onSubmit={applyFilters}>
          <div className={styles.field}>
            <label htmlFor="report-from">From date</label>
            <input id="report-from" name="fromDate" type="date" defaultValue={filters.fromDate} key={`from-${filters.fromDate}`} />
          </div>
          <div className={styles.field}>
            <label htmlFor="report-to">To date</label>
            <input id="report-to" name="toDate" type="date" defaultValue={filters.toDate} key={`to-${filters.toDate}`} />
          </div>
          <div className={styles.field}>
            <label htmlFor="report-ledger">Ledger</label>
            <select id="report-ledger" name="ledgerId" defaultValue={filters.ledgerId} key={`ledger-${filters.ledgerId}`}>
              <option value="">{isOrgAdmin ? "All permitted ledgers" : "Select a ledger"}</option>
              {ledgers.map((ledger) => (
                <option key={ledger.id} value={ledger.id}>
                  {ledger.displayName}
                </option>
              ))}
            </select>
          </div>
          <div className={styles.field}>
            <label htmlFor="report-event">Event</label>
            <select id="report-event" name="entryEvent" defaultValue={filters.entryEvent} key={`event-${filters.entryEvent}`}>
              <option value="">Any event</option>
              {EXPORT_ENTRY_EVENTS.map((event) => (
                <option key={event} value={event}>
                  {event}
                </option>
              ))}
            </select>
          </div>
          {tab === "Search" && (
            <div className={styles.field}>
              <label htmlFor="report-q">Reference or description</label>
              <input id="report-q" name="q" defaultValue={filters.q} key={`q-${filters.q}`} minLength={2} />
            </div>
          )}
          <button type="submit" className={styles.secondaryButton}>
            Apply filters
          </button>
        </form>
      )}
      {tab === "Activity" && activity && (
        <section aria-live="polite">
          <h2 className={styles.heading}>{filters.ledgerId ? "Ledger activity" : "Organization activity"}</h2>
          <p>
            {activity.entryCount} entries. Net primary movement <MoneyText paise={activity.netPrimaryPaiseMovement} />.
          </p>
          <p className={styles.subheading}>
            {activity.fromDate} through {activity.toDate}, inclusive entry dates.
          </p>
        </section>
      )}
      {tab === "Search" && search && (
        <section aria-labelledby="report-search-heading">
          <h2 id="report-search-heading" className={styles.heading}>
            Posted entries
          </h2>
          <p className={styles.subheading} aria-live="polite">
            {search.totalCount === 0
              ? "No posted entries match these filters."
              : `${search.totalCount} entries. Page ${search.page + 1}.`}
          </p>
          {search.entries.length > 0 && (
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
                  {search.entries.map((entry) => (
                    <tr key={entry.entryId}>
                      <td>{entry.entryDate}</td>
                      <td>{entry.entryEvent}</td>
                      <td>
                        <Link href={`/ledgers/${entry.ledgerId}/entries/${entry.entryId}`}>{entry.description}</Link>
                      </td>
                      <td>
                        <MoneyText paise={entry.amountPaise} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          <div className={styles.actions}>
            <button type="button" className={styles.secondaryButton} disabled={search.page <= 0} onClick={() => goToPage(search.page - 1)}>
              Previous page
            </button>
            <button
              type="button"
              className={styles.secondaryButton}
              disabled={(search.page + 1) * search.size >= search.totalCount}
              onClick={() => goToPage(search.page + 1)}
            >
              Next page
            </button>
          </div>
        </section>
      )}
      {tab === "Export" && (
        <section aria-labelledby="report-export-heading">
          <h2 id="report-export-heading" className={styles.heading}>
            CSV export
          </h2>
          <p className={styles.subheading}>
            PDF is not available. CSV jobs run on the server. Downloads stay on this site and use your current access.
          </p>
          <p className={styles.contextBanner}>
            {narrowed
              ? "This CSV includes only the businesses selected for this session."
              : "No business is selected, so this CSV includes every business and ledger you can currently read."}
          </p>
          <div className={styles.toolbar}>
            <div className={styles.field}>
              <label htmlFor="export-type">Report</label>
              <select
                id="export-type"
                value={exportType}
                onChange={(event) => setExportType(event.target.value as CsvExportType)}
              >
                <option value="OVERVIEW">Overview balances</option>
                <option value="LEDGER_ACTIVITY">Ledger activity</option>
                {isOrgAdmin && <option value="ORG_ACTIVITY">Organization activity</option>}
                <option value="ENTRY_SEARCH">Entry search</option>
              </select>
            </div>
            <button type="button" className={styles.primaryButton} disabled={exporting} onClick={() => void submitExport()}>
              {exporting ? "Requesting export" : "Create CSV export"}
            </button>
            {savedAttempt && (
              <>
                <button type="button" className={styles.secondaryButton} disabled={exporting} onClick={() => void retrySavedExport()}>
                  Retry saved export
                </button>
                <button
                  type="button"
                  className={styles.secondaryButton}
                  onClick={() => {
                    const attemptScope = exportScope();
                    if (attemptScope) {
                      discardExportCreate(window.sessionStorage, attemptScope);
                    }
                    setSavedAttempt(null);
                    setExportMessage("Export attempt discarded. The next create uses a new request.");
                  }}
                >
                  Discard attempt
                </button>
              </>
            )}
          </div>
          <p role="status" aria-live="polite">
            {exportMessage}
          </p>
          {job && (
            <div className={styles.contextBanner}>
              <p>
                Job {job.status}
                {job.rowCount != null ? `, ${job.rowCount} rows` : ""}.
                {job.expiresAt ? ` Expires ${job.expiresAt}.` : ""}
              </p>
              {job.lastError && <p>The export failed and can be requested again.</p>}
              {job.status === "COMPLETED" && (
                <a className={styles.primaryButton} href={exportDownloadPath(scope, job.id)}>
                  Download CSV
                </a>
              )}
              {(job.status === "FAILED" || job.status === "EXPIRED") && (
                <button type="button" className={styles.secondaryButton} onClick={() => void submitExport()}>
                  Retry export
                </button>
              )}
            </div>
          )}
        </section>
      )}
    </div>
  );
}
