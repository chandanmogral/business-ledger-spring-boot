/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed report fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { MetricIcon } from "@/components/shell/icons";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { EmptyState } from "@/components/ui/EmptyState";
import { fetchFinancialJson, fetchLedgerList } from "@/lib/client/financial-fetch";
import { createReportExport, exportDownloadPath } from "@/lib/client/report-export-client";
import { isIsoDateOnly, todayIsoDateOnly, validateDateRange } from "@/lib/dates";
import {
  ledgersAcrossBusinessesCaption,
  presentReportOverview,
  reportPurposeLabel,
  type ReportBalanceRow,
  type ReportFetchPhase,
  type ReportOverviewModel,
} from "@/lib/financial/report-balances";
import type { LedgerSummary, OverviewResponse } from "@/lib/financial/types";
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
  availableExportTypes,
  buildExportCreateBody,
  EXPORT_ENTRY_EVENTS,
  exportFieldSupport,
  exportPollShouldContinue,
  nextExportPollDelayMs,
  parseExportCreateBody,
  type CsvExportType,
  type ExportCreateBody,
  type ExportJob,
} from "@/lib/reports/export-contract";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";

function defaultDateRange(): { fromDate: string; toDate: string } {
  const toDate = todayIsoDateOnly();
  const from = new Date();
  from.setDate(from.getDate() - 30);
  const fromDate = `${from.getFullYear()}-${String(from.getMonth() + 1).padStart(2, "0")}-${String(from.getDate()).padStart(2, "0")}`;
  return { fromDate, toDate };
}

function validateReportDateRange(fromDate: string, toDate: string): string | null {
  if (!fromDate || !toDate) {
    return "Choose both From and To dates.";
  }
  if (!isIsoDateOnly(fromDate) || !isIsoDateOnly(toDate)) {
    return "Use YYYY-MM-DD dates.";
  }
  if (validateDateRange(fromDate, toDate)) {
    return "From date must be on or before To date.";
  }
  return null;
}

function buildLedgerDetailHref(ledgerId: string, fromDate: string, toDate: string): string {
  const params = new URLSearchParams();
  if (!validateReportDateRange(fromDate, toDate)) {
    params.set("fromDate", fromDate);
    params.set("toDate", toDate);
  }
  const query = params.toString();
  const path = `/ledgers/${encodeURIComponent(ledgerId)}`;
  return query ? `${path}?${query}` : path;
}

function formatExportValidationMessage(error: string): string {
  if (error === "fromDate must be on or before toDate.") {
    return "Start date must be on or before end date.";
  }
  return error;
}

export function ReportsWorkspace() {
  const { organizationId, businessIds, capabilities, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const scopeKey = useMemo(
    () => `${organizationId ?? ""}:${[...businessIds].sort().join(",")}`,
    [organizationId, businessIds],
  );
  const searchParams = useSearchParams();
  const router = useRouter();
  const requestedExportTab = searchParams.get("tab")?.toLowerCase() === "export";

  const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
  const isOrgAdmin = org?.orgRole === "ORG_ADMIN";
  const businessNames = useMemo(() => {
    if (!org) return new Map<string, string>();
    return new Map(org.businesses.map((business) => [business.businessId, business.name]));
  }, [org]);

  const [ledgers, setLedgers] = useState<LedgerSummary[]>([]);
  const [overview, setOverview] = useState<OverviewResponse | null>(null);
  const [overviewPhase, setOverviewPhase] = useState<ReportFetchPhase>("loading");
  const [purposePhase, setPurposePhase] = useState<ReportFetchPhase>("loading");
  const [retryToken, setRetryToken] = useState(0);

  const defaults = useMemo(() => defaultDateRange(), []);
  const urlFrom = searchParams.get("fromDate") ?? "";
  const urlTo = searchParams.get("toDate") ?? "";
  const hasValidUrlRange = !validateReportDateRange(urlFrom, urlTo);
  const initialFromDate = hasValidUrlRange ? urlFrom : defaults.fromDate;
  const initialToDate = hasValidUrlRange ? urlTo : defaults.toDate;

  const [draftFromDate, setDraftFromDate] = useState(isIsoDateOnly(urlFrom) ? urlFrom : defaults.fromDate);
  const [draftToDate, setDraftToDate] = useState(isIsoDateOnly(urlTo) ? urlTo : defaults.toDate);
  const [appliedFromDate, setAppliedFromDate] = useState(initialFromDate);
  const [appliedToDate, setAppliedToDate] = useState(initialToDate);
  const [dateRangeError, setDateRangeError] = useState<string | null>(() =>
    urlFrom || urlTo ? validateReportDateRange(urlFrom, urlTo) : null,
  );

  const [exportOpen, setExportOpen] = useState(requestedExportTab);
  const [exportType, setExportType] = useState<CsvExportType>("OVERVIEW");
  const [exportFromDate, setExportFromDate] = useState(initialFromDate);
  const [exportToDate, setExportToDate] = useState(initialToDate);
  const [exportLedgerId, setExportLedgerId] = useState(searchParams.get("ledgerId") ?? "");
  const [exportEntryEvent, setExportEntryEvent] = useState(searchParams.get("entryEvent") ?? "");
  const [exportTextQuery, setExportTextQuery] = useState(searchParams.get("q") ?? "");
  const [job, setJob] = useState<ExportJob | null>(null);
  const [exportMessage, setExportMessage] = useState<string | null>(null);
  const [exporting, setExporting] = useState(false);
  const [sessionId, setSessionId] = useState<string | null>(null);
  const [savedAttempt, setSavedAttempt] = useState<PendingExportCreate | null>(null);

  const exportButtonRef = useRef<HTMLButtonElement | null>(null);
  const exportTypeRef = useRef<HTMLSelectElement | null>(null);

  useEffect(() => {
    if (requestedExportTab) {
      setExportOpen(true);
    }
  }, [requestedExportTab]);

  useEffect(() => {
    if (!urlFrom && !urlTo) {
      setDraftFromDate(defaults.fromDate);
      setDraftToDate(defaults.toDate);
      setAppliedFromDate(defaults.fromDate);
      setAppliedToDate(defaults.toDate);
      setExportFromDate(defaults.fromDate);
      setExportToDate(defaults.toDate);
      setDateRangeError(null);
      return;
    }
    setDraftFromDate(isIsoDateOnly(urlFrom) ? urlFrom : defaults.fromDate);
    setDraftToDate(isIsoDateOnly(urlTo) ? urlTo : defaults.toDate);
    const validation = validateReportDateRange(urlFrom, urlTo);
    if (!validation) {
      setAppliedFromDate(urlFrom);
      setAppliedToDate(urlTo);
      setExportFromDate(urlFrom);
      setExportToDate(urlTo);
      setDateRangeError(null);
    } else {
      setDateRangeError(validation);
    }
  }, [defaults.fromDate, defaults.toDate, urlFrom, urlTo]);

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
      setSavedAttempt(null);
      return;
    }
    setSavedAttempt(loadExportCreate(window.sessionStorage, sessionId, organizationId));
  }, [organizationId, sessionId]);

  useEffect(() => {
    setJob(null);
    setExportMessage(null);
  }, [scopeKey]);

  useEffect(() => {
    if (!isOrgAdmin && exportType === "ORG_ACTIVITY") {
      setExportType("OVERVIEW");
    }
  }, [exportType, isOrgAdmin]);

  useEffect(() => {
    if (exportLedgerId && ledgers.length > 0 && !ledgers.some((ledger) => ledger.id === exportLedgerId)) {
      setExportLedgerId("");
    }
  }, [exportLedgerId, ledgers]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setOverviewPhase(scopeStatus === "loading" ? "loading" : "error");
      setPurposePhase(scopeStatus === "loading" ? "loading" : "error");
      setOverview(null);
      setLedgers([]);
      return;
    }
    let cancelled = false;
    setOverviewPhase("loading");
    setPurposePhase("loading");
    setOverview(null);
    setLedgers([]);
    void (async () => {
      const [overviewResult, ledgerResult] = await Promise.all([
        fetchFinancialJson<OverviewResponse>("/api/bff/financial/overview", scope),
        fetchLedgerList<LedgerSummary[]>(scope),
      ]);
      if (cancelled) return;
      if (!overviewResult.ok) {
        setOverviewPhase(overviewResult.status === 403 ? "denied" : "error");
        setOverview(null);
      } else {
        setOverview(overviewResult.data);
        setOverviewPhase("ready");
      }
      if (!ledgerResult.ok) {
        setPurposePhase(ledgerResult.status === 403 ? "denied" : "error");
        setLedgers([]);
      } else {
        setLedgers(ledgerResult.data);
        setPurposePhase("ready");
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [organizationId, retryToken, scope, scopeStatus]);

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

  function closeExportDialog() {
    setExportOpen(false);
    if (requestedExportTab) {
      const params = new URLSearchParams(searchParams.toString());
      params.delete("tab");
      const query = params.toString();
      router.replace(query ? `/reports?${query}` : "/reports");
    }
    window.requestAnimationFrame(() => {
      exportButtonRef.current?.focus();
    });
  }

  const closeExportRef = useRef(closeExportDialog);
  useEffect(() => {
    closeExportRef.current = closeExportDialog;
  });

  useEffect(() => {
    if (!exportOpen) {
      return;
    }
    exportTypeRef.current?.focus();
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.preventDefault();
        closeExportRef.current();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [exportOpen]);

  function exportScope(): ExportAttemptScope | null {
    if (!sessionId || !organizationId) {
      return null;
    }
    return { sessionId, organizationId, businessIds };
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
          ? "The export request may have been accepted. Retry uses the same request and will not start a second export."
          : result.status === 409
            ? "This request does not match the saved export. Retry the saved export or discard it to start over."
            : result.status === 403
              ? "You cannot export this report for the current scope."
              : "Could not create the export.",
      );
      return;
    }
    confirmExportCreate(window.sessionStorage, attemptScope, idempotencyKey);
    setSavedAttempt(null);
    setJob(result.data);
  }

  async function submitExport(event?: FormEvent<HTMLFormElement>) {
    event?.preventDefault();
    if (exporting || !organizationId) return;
    const attemptScope = exportScope();
    if (!attemptScope) {
      setExportMessage("Sign in again before creating an export.");
      return;
    }
    const rawBody = buildExportCreateBody({
      reportType: exportType,
      fromDate: exportFromDate,
      toDate: exportToDate,
      ledgerId: exportLedgerId,
      entryEvent: exportEntryEvent,
      textQuery: exportTextQuery,
      businessIds,
    });
    const parsed = parseExportCreateBody(rawBody);
    if (!parsed.ok) {
      setExportMessage(formatExportValidationMessage(parsed.error));
      return;
    }
    const started = beginExportCreate(window.sessionStorage, attemptScope, parsed.body);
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

  function applyOverviewDateRange(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const validation = validateReportDateRange(draftFromDate, draftToDate);
    if (validation) {
      setDateRangeError(validation);
      return;
    }
    setDateRangeError(null);
    setAppliedFromDate(draftFromDate);
    setAppliedToDate(draftToDate);
    setExportFromDate(draftFromDate);
    setExportToDate(draftToDate);
    const params = new URLSearchParams(searchParams.toString());
    params.set("fromDate", draftFromDate);
    params.set("toDate", draftToDate);
    router.replace(`/reports?${params.toString()}`);
  }

  const accessibleLedgerIds = useMemo(() => {
    const allowed = new Set<string>();
    if (scopeStatus !== "ok" || !organizationId || purposePhase !== "ready" || !capabilities.includes("nav.ledgers")) {
      return allowed;
    }
    const orgBusinesses = new Set((org?.businesses ?? []).map((business) => business.businessId));
    const selectedBusinesses = businessIds.length > 0 ? new Set(businessIds) : null;
    for (const ledger of ledgers) {
      if (!orgBusinesses.has(ledger.businessId)) {
        continue;
      }
      if (selectedBusinesses && !selectedBusinesses.has(ledger.businessId)) {
        continue;
      }
      allowed.add(ledger.id);
    }
    return allowed;
  }, [businessIds, capabilities, ledgers, org, organizationId, purposePhase, scopeStatus]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No report access" description="Choose an organization and businesses you can read." />;
  }

  const overviewModel = presentReportOverview({
    organizationBusinessCount: org ? org.businesses.length : null,
    overview: overviewPhase,
    purposes: purposePhase,
    overviewLedgers: overview?.ledgers ?? null,
    purposeLedgers: purposePhase === "ready" ? ledgers : null,
  });

  const canExport =
    scopeStatus === "ok" &&
    Boolean(organizationId) &&
    overviewModel.kind !== "access-denied" &&
    overviewModel.kind !== "empty-scope";

  const exportTypeOptions = availableExportTypes(isOrgAdmin);
  const fieldSupport = exportFieldSupport(exportType);

  return (
    <div className={styles.page}>
      <header className={`${styles.pageHeader} ${styles.reportsHeader}`}>
        <h1 className={styles.heading}>Reports</h1>
        <div className={styles.pageHeaderActions}>
          <button
            ref={exportButtonRef}
            type="button"
            className={styles.primaryButton}
            aria-haspopup="dialog"
            aria-expanded={exportOpen}
            disabled={!canExport}
            onClick={() => setExportOpen(true)}
          >
            Export
          </button>
        </div>
      </header>

      <OverviewPanel
        model={overviewModel}
        businessNames={businessNames}
        accessibleLedgerIds={accessibleLedgerIds}
        fromDate={appliedFromDate}
        toDate={appliedToDate}
        draftFromDate={draftFromDate}
        draftToDate={draftToDate}
        dateRangeError={dateRangeError}
        onDraftFromChange={(value) => {
          setDraftFromDate(value);
          if (dateRangeError) setDateRangeError(null);
        }}
        onDraftToChange={(value) => {
          setDraftToDate(value);
          if (dateRangeError) setDateRangeError(null);
        }}
        onApplyDateRange={applyOverviewDateRange}
        onRetry={() => setRetryToken((value) => value + 1)}
      />

      {exportOpen && canExport ? (
        <div
          className={styles.dialogBackdrop}
          onClick={(event) => {
            if (event.target === event.currentTarget) {
              closeExportDialog();
            }
          }}
        >
          <section
            className={styles.dialog}
            role="dialog"
            aria-modal="true"
            aria-labelledby="export-dialog-title"
          >
            <div className={styles.dialogHeader}>
              <h2 id="export-dialog-title" className={styles.dialogTitle}>
                Export CSV
              </h2>
              <button type="button" className={styles.dialogClose} onClick={closeExportDialog}>
                Close
              </button>
            </div>

            <form className={styles.dialogForm} onSubmit={(event) => void submitExport(event)}>
              <div className={styles.field}>
                <label htmlFor="export-type">Report</label>
                <select
                  ref={exportTypeRef}
                  id="export-type"
                  value={exportType}
                  onChange={(event) => {
                    setExportType(event.target.value as CsvExportType);
                    setExportMessage(null);
                  }}
                >
                  {exportTypeOptions.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </select>
              </div>

              {fieldSupport.dateRange ? (
                <div className={styles.dialogDates}>
                  <div className={styles.field}>
                    <label htmlFor="export-from">From date</label>
                    <input
                      id="export-from"
                      type="date"
                      value={exportFromDate}
                      onChange={(event) => setExportFromDate(event.target.value)}
                      required
                    />
                  </div>
                  <div className={styles.field}>
                    <label htmlFor="export-to">To date</label>
                    <input
                      id="export-to"
                      type="date"
                      value={exportToDate}
                      onChange={(event) => setExportToDate(event.target.value)}
                      required
                    />
                  </div>
                </div>
              ) : null}

              {fieldSupport.ledger ? (
                <div className={styles.field}>
                  <label htmlFor="export-ledger">Ledger</label>
                  <select
                    id="export-ledger"
                    value={exportLedgerId}
                    onChange={(event) => setExportLedgerId(event.target.value)}
                    required={fieldSupport.ledgerRequired}
                  >
                    <option value="">
                      {fieldSupport.ledgerRequired
                        ? "Select a ledger"
                        : isOrgAdmin
                          ? "All permitted ledgers"
                          : "All visible ledgers"}
                    </option>
                    {ledgers.map((ledger) => (
                      <option key={ledger.id} value={ledger.id}>
                        {ledger.displayName}
                      </option>
                    ))}
                  </select>
                </div>
              ) : null}

              {fieldSupport.entryEvent ? (
                <div className={styles.field}>
                  <label htmlFor="export-event">Event</label>
                  <select
                    id="export-event"
                    value={exportEntryEvent}
                    onChange={(event) => setExportEntryEvent(event.target.value)}
                  >
                    <option value="">Any event</option>
                    {EXPORT_ENTRY_EVENTS.map((event) => (
                      <option key={event} value={event}>
                        {event.replaceAll("_", " ")}
                      </option>
                    ))}
                  </select>
                </div>
              ) : null}

              {fieldSupport.textQuery ? (
                <div className={styles.field}>
                  <label htmlFor="export-q">Reference or description</label>
                  <input
                    id="export-q"
                    type="text"
                    value={exportTextQuery}
                    minLength={2}
                    placeholder="Optional (at least 2 characters)"
                    onChange={(event) => setExportTextQuery(event.target.value)}
                  />
                </div>
              ) : null}

              <div className={styles.actions}>
                <button type="submit" className={styles.primaryButton} disabled={exporting}>
                  {exporting ? "Creating export…" : "Create CSV export"}
                </button>
                {savedAttempt ? (
                  <>
                    <button
                      type="button"
                      className={styles.secondaryButton}
                      disabled={exporting}
                      onClick={() => void retrySavedExport()}
                    >
                      Retry saved export
                    </button>
                    <button
                      type="button"
                      className={styles.secondaryButton}
                      disabled={exporting}
                      onClick={() => {
                        const attemptScope = exportScope();
                        if (attemptScope) {
                          discardExportCreate(window.sessionStorage, attemptScope);
                        }
                        setSavedAttempt(null);
                        setExportMessage("Saved export cleared.");
                      }}
                    >
                      Discard
                    </button>
                  </>
                ) : null}
              </div>
            </form>

            {exportMessage ? (
              <p className={styles.dialogStatus} role="status" aria-live="polite">
                {exportMessage}
              </p>
            ) : null}

            {job ? (
              <div className={styles.exportJobBox} aria-live="polite">
                <p className={styles.exportJobText}>
                  {job.status === "COMPLETED"
                    ? `CSV ready${job.rowCount != null ? ` (${job.rowCount} rows)` : ""}.`
                    : job.status === "FAILED"
                      ? "Export failed."
                      : job.status === "EXPIRED"
                        ? "Export expired."
                        : "Preparing CSV…"}
                </p>
                {job.status === "COMPLETED" ? (
                  <a className={styles.primaryButton} href={exportDownloadPath(scope, job.id)}>
                    Download CSV
                  </a>
                ) : null}
                {job.status === "FAILED" || job.status === "EXPIRED" ? (
                  <button
                    type="button"
                    className={styles.secondaryButton}
                    disabled={exporting}
                    onClick={() => void submitExport()}
                  >
                    Retry export
                  </button>
                ) : null}
              </div>
            ) : null}
          </section>
        </div>
      ) : null}
    </div>
  );
}

function OverviewPanel({
  model,
  businessNames,
  accessibleLedgerIds,
  fromDate,
  toDate,
  draftFromDate,
  draftToDate,
  dateRangeError,
  onDraftFromChange,
  onDraftToChange,
  onApplyDateRange,
  onRetry,
}: {
  model: ReportOverviewModel;
  businessNames: Map<string, string>;
  accessibleLedgerIds: Set<string>;
  fromDate: string;
  toDate: string;
  draftFromDate: string;
  draftToDate: string;
  dateRangeError: string | null;
  onDraftFromChange: (value: string) => void;
  onDraftToChange: (value: string) => void;
  onApplyDateRange: (event: FormEvent<HTMLFormElement>) => void;
  onRetry: () => void;
}) {
  const [ledgerQuery, setLedgerQuery] = useState("");
  if (model.kind === "access-denied") {
    return <EmptyState title="No report access" description={model.message} />;
  }
  if (model.kind === "empty-scope") {
    return <EmptyState title="No businesses in this scope" description={model.message} />;
  }
  if (model.kind === "api-error") {
    return (
      <div className={styles.errorBox} role="alert">
        <p>{model.message}</p>
        <div className={styles.actions}>
          <button type="button" className={styles.secondaryButton} onClick={onRetry}>
            Retry
          </button>
        </div>
      </div>
    );
  }

  const rows = model.kind === "loading" ? [] : model.rows;
  const normalizedLedgerQuery = ledgerQuery.trim().toLocaleLowerCase();
  const filteredRows = normalizedLedgerQuery
    ? rows.filter((row) => row.displayName.toLocaleLowerCase().includes(normalizedLedgerQuery))
    : rows;
  return (
    <div className={styles.page}>
      <SummaryCards model={model} />
      {model.kind === "unavailable" ? (
        <p className={styles.purposeNotice} role="status">
          {model.message}
        </p>
      ) : null}
      {model.kind === "ready" && model.unclassifiedNotice ? (
        <p className={styles.purposeNotice} role="status">
          {model.unclassifiedNotice}
        </p>
      ) : null}
      {model.kind !== "loading" ? (
        <section aria-labelledby="report-overview-heading" className={styles.sectionBlock}>
          <div className={styles.sectionHeader}>
            <h2 id="report-overview-heading" className={styles.heading}>
              Current ledger balances
            </h2>
            <div className={styles.reportFilters}>
              <form className={styles.compactDateForm} onSubmit={onApplyDateRange} noValidate>
                <div className={styles.compactDateField}>
                  <label htmlFor="report-from-date">From</label>
                  <input
                    id="report-from-date"
                    name="fromDate"
                    type="date"
                    value={draftFromDate}
                    onChange={(event) => onDraftFromChange(event.target.value)}
                  />
                </div>
                <div className={styles.compactDateField}>
                  <label htmlFor="report-to-date">To</label>
                  <input
                    id="report-to-date"
                    name="toDate"
                    type="date"
                    value={draftToDate}
                    onChange={(event) => onDraftToChange(event.target.value)}
                  />
                </div>
                <button type="submit" className={styles.secondaryButton}>
                  Apply
                </button>
              </form>
              <div className={styles.ledgerSearchField}>
                <label htmlFor="report-ledger-search">Search ledgers</label>
                <div className={styles.ledgerSearchControl}>
                  <input
                    id="report-ledger-search"
                    type="search"
                    value={ledgerQuery}
                    onChange={(event) => setLedgerQuery(event.target.value)}
                    placeholder="Search by ledger name"
                    autoComplete="off"
                  />
                  {ledgerQuery ? (
                    <button
                      type="button"
                      className={styles.clearLedgerSearch}
                      onClick={() => setLedgerQuery("")}
                      aria-label="Clear ledger search"
                    >
                      Clear
                    </button>
                  ) : null}
                </div>
              </div>
            </div>
          </div>
          {dateRangeError ? (
            <p className={styles.fieldError} role="alert">
              {dateRangeError}
            </p>
          ) : null}
          {rows.length === 0 && model.kind === "ready" ? (
            <EmptyState title="No balances" description="There are no ledgers in this scope." />
          ) : null}
          {rows.length > 0 && filteredRows.length === 0 ? (
            <section className={styles.card} aria-label="No matching ledgers">
              <h2 className={styles.panelTitle}>No matching ledgers</h2>
              <p className={styles.panelBody}>No ledger names match “{ledgerQuery.trim()}”.</p>
              <button type="button" className={styles.secondaryButton} onClick={() => setLedgerQuery("")}>
                Clear search
              </button>
            </section>
          ) : null}
          {filteredRows.length > 0 ? (
            <BalanceTable
              rows={filteredRows}
              businessNames={businessNames}
              accessibleLedgerIds={accessibleLedgerIds}
              fromDate={fromDate}
              toDate={toDate}
            />
          ) : null}
        </section>
      ) : null}
    </div>
  );
}

function SummaryCards({ model }: { model: ReportOverviewModel }) {
  const totals = model.kind === "ready" ? model.totals : null;
  const cards: Array<{
    icon: "receivable" | "payable" | "net" | "ledgers";
    label: string;
    caption: string;
    value: string | null;
    money: boolean;
  }> = [
    {
      icon: "receivable",
      label: "Receivable",
      caption: "Customers owe us",
      value: totals?.receivablePaise ?? null,
      money: true,
    },
    {
      icon: "payable",
      label: "Payable",
      caption: "We owe suppliers",
      value: totals?.payablePaise ?? null,
      money: true,
    },
    {
      icon: "net",
      label: "Net position",
      caption: "Receivable − payable",
      value: totals?.netPaise ?? null,
      money: true,
    },
    {
      icon: "ledgers",
      label: "Ledgers",
      caption: totals ? ledgersAcrossBusinessesCaption(totals.businessCount) : "",
      value: totals ? String(totals.ledgerCount) : null,
      money: false,
    },
  ];
  return (
    <div className={styles.summaryGrid} aria-label="Current balance summary" aria-busy={model.kind === "loading"}>
      {cards.map((card) => {
        const iconClass = [
          styles.metricIcon,
          card.icon === "payable" || card.icon === "ledgers" ? styles.metricIconPayable : "",
          card.icon === "net" ? styles.metricIconNet : "",
        ]
          .filter(Boolean)
          .join(" ");
        return (
          <article key={card.label} className={`${styles.metricCard} ${styles.reportCard}`}>
            <div className={styles.metricTop}>
              <span className={iconClass}>
                <MetricIcon name={card.icon} />
              </span>
              <p className={styles.balanceLabel}>{card.label}</p>
            </div>
            {model.kind === "loading" ? (
              <div className={styles.metricSkeleton} aria-busy="true">
                <span className="bl-sr-only">Loading {card.label}</span>
              </div>
            ) : (
              <p className={styles.balanceValue}>
                {card.value == null ? (
                  "Unavailable"
                ) : card.money ? (
                  <MoneyText paise={card.value} />
                ) : (
                  card.value
                )}
              </p>
            )}
            {card.caption ? <p className={styles.metricNote}>{card.caption}</p> : null}
          </article>
        );
      })}
    </div>
  );
}

function BalanceTable({
  rows,
  businessNames,
  accessibleLedgerIds,
  fromDate,
  toDate,
}: {
  rows: ReportBalanceRow[];
  businessNames: Map<string, string>;
  accessibleLedgerIds: Set<string>;
  fromDate: string;
  toDate: string;
}) {
  return (
    <div className={styles.tableWrap}>
      <table className={`${styles.table} ${styles.stack}`}>
        <thead>
          <tr>
            <th scope="col">Ledger</th>
            <th scope="col">Business</th>
            <th scope="col">Purpose</th>
            <th scope="col" className={styles.numeric}>
              Balance
            </th>
            <th scope="col" className={styles.actionCol}>
              Action
            </th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row, index) => {
            const businessName = businessNames.get(row.businessId);
            const canOpen = accessibleLedgerIds.has(row.ledgerId);
            return (
              <tr key={`${row.ledgerId}-${index}`}>
                <td data-label="Ledger">
                  {canOpen ? (
                    <Link className={styles.linkButton} href={`/ledgers/${encodeURIComponent(row.ledgerId)}`}>
                      {row.displayName}
                    </Link>
                  ) : (
                    <span>{row.displayName}</span>
                  )}
                </td>
                <td data-label="Business">
                  {businessName ?? <span aria-label="Business name unavailable">—</span>}
                </td>
                <td data-label="Purpose">
                  <span className={purposeClass(row.purpose)}>{reportPurposeLabel(row.purpose)}</span>
                </td>
                <td data-label="Balance" className={styles.numeric}>
                  {row.balancePaise == null ? (
                    <span aria-label="Amount unavailable">—</span>
                  ) : (
                    <MoneyText paise={row.balancePaise} />
                  )}
                </td>
                <td data-label="Action" className={styles.actionCell}>
                  {canOpen ? (
                    <div className={styles.tableRowActions}>
                      <Link
                        className={`${styles.secondaryButton} ${styles.tableActionButton}`}
                        href={buildLedgerDetailHref(row.ledgerId, fromDate, toDate)}
                      >
                        View ledger
                      </Link>
                    </div>
                  ) : (
                    <span aria-label="Action unavailable">—</span>
                  )}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

function purposeClass(purpose: ReportBalanceRow["purpose"]): string {
  if (purpose === "RECEIVABLE") return styles.purposeCustomer;
  if (purpose === "PAYABLE") return styles.purposeSupplier;
  return styles.purposeUnknown;
}
