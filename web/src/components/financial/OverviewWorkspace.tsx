/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { MetricIcon } from "@/components/shell/icons";
import { EmptyState } from "@/components/ui/EmptyState";
import { getApprovals } from "@/lib/client/approvals-client";
import { fetchFinancialJson, fetchLedgerList } from "@/lib/client/financial-fetch";
import type { SubmissionList } from "@/lib/approvals/types";
import { formatDateOnly, isIsoDateOnly, todayIsoDateOnly, validateDateRange } from "@/lib/dates";
import { entryTypePresentation } from "@/lib/financial/entry-presentation";
import { eventActivityLabel } from "@/lib/financial/event-types";
import { flowSeries } from "@/lib/financial/flow-series";
import {
  dashboardSideMetric,
  detectPreset,
  presetRange,
  previousPeriod,
  summarizeLedgerBalances,
  unclassifiedPurposeNotice,
  type DashboardSideMetric,
  type DatePreset,
} from "@/lib/financial/overview-metrics";
import type { EntrySearchResponse, EntrySearchRow, LedgerSummary } from "@/lib/financial/types";
import { paiseToBigInt } from "@/lib/money";
import { AttentionPanel, type ApprovalsLoad } from "./AttentionPanel";
import { FlowChart } from "./FlowChart";
import { MoneyText } from "./MoneyText";
import { TopBalances } from "./TopBalances";
import styles from "./FinancialLayout.module.css";
import ov from "./Overview.module.css";

type LoadState<T> = { status: "loading" } | { status: "error"; message: string } | { status: "ready"; data: T };

const RECENT_SIZE = 10;

export function OverviewWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const searchParams = useSearchParams();
  const router = useRouter();
  const pathname = usePathname();
  const today = useMemo(() => todayIsoDateOnly(), []);
  const month = presetRange("month", today);
  const urlFrom = searchParams.get("fromDate") ?? "";
  const urlTo = searchParams.get("toDate") ?? "";
  const fromDate = isIsoDateOnly(urlFrom) ? urlFrom : month.from;
  const toDate = isIsoDateOnly(urlTo) ? urlTo : month.to;
  const rangeError = validateDateRange(fromDate, toDate);
  const [forceCustom, setForceCustom] = useState(false);
  const preset = forceCustom || rangeError ? "custom" : detectPreset(fromDate, toDate, today);

  const [ledgers, setLedgers] = useState<LoadState<LedgerSummary[]>>({ status: "loading" });
  const [activity, setActivity] = useState<LoadState<EntrySearchResponse>>({ status: "loading" });
  const [volume, setVolume] = useState<LoadState<EntrySearchRow[]>>({ status: "loading" });
  const [priorCount, setPriorCount] = useState<number | null>(null);
  const [approvals, setApprovals] = useState<ApprovalsLoad>({ status: "loading" });
  const [retryToken, setRetryToken] = useState(0);

  const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
  const businessNames = useMemo(() => {
    if (!org) return new Map<string, string>();
    return new Map(org.businesses.map((business) => [business.businessId, business.name]));
  }, [org]);

  useEffect(() => {
    if (isIsoDateOnly(urlFrom) && isIsoDateOnly(urlTo)) {
      return;
    }
    const params = new URLSearchParams(searchParams.toString());
    params.set("fromDate", month.from);
    params.set("toDate", month.to);
    router.replace(params.size ? `${pathname}?${params.toString()}` : pathname);
  }, [month.from, month.to, pathname, router, searchParams, urlFrom, urlTo]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      const waiting = scopeStatus === "loading";
      setLedgers(waiting ? { status: "loading" } : { status: "error", message: "Overview is unavailable for this scope." });
      setActivity(waiting ? { status: "loading" } : { status: "error", message: "Activity is unavailable for this scope." });
      setVolume(waiting ? { status: "loading" } : { status: "error", message: "Activity is unavailable for this scope." });
      setPriorCount(null);
      return;
    }
    let cancelled = false;
    setLedgers({ status: "loading" });
    setActivity(rangeError ? { status: "error", message: rangeError } : { status: "loading" });
    setVolume(rangeError ? { status: "error", message: rangeError } : { status: "loading" });
    setPriorCount(null);
    const prior = rangeError ? null : previousPeriod(fromDate, toDate);
    const recentParams = new URLSearchParams({ fromDate, toDate, page: "0", size: String(RECENT_SIZE) });
    void (async () => {
      const ledgerResult = await fetchLedgerList<LedgerSummary[]>(scope);
      if (cancelled) return;
      if (!ledgerResult.ok) {
        setLedgers({
          status: "error",
          message: ledgerResult.status === 403 ? "You do not have access to this scope." : "Could not load ledger balances.",
        });
      } else {
        setLedgers({ status: "ready", data: ledgerResult.data });
      }
      if (rangeError || !prior) {
        return;
      }
      const [recentResult, priorResult] = await Promise.all([
        fetchFinancialJson<EntrySearchResponse>(`/api/bff/financial/reports/entries?${recentParams.toString()}`, scope),
        fetchFinancialJson<EntrySearchResponse>(
          `/api/bff/financial/reports/entries?${new URLSearchParams({ fromDate: prior.from, toDate: prior.to, page: "0", size: "1" }).toString()}`,
          scope,
        ),
      ]);
      if (cancelled) return;
      if (!recentResult.ok) {
        setActivity({
          status: "error",
          message: recentResult.status === 403 ? "Activity is not available for this scope." : "Could not load recent activity.",
        });
      } else {
        setActivity({ status: "ready", data: recentResult.data });
      }
      if (priorResult.ok) {
        setPriorCount(priorResult.data.totalCount);
      }
      const posted = await loadPostedEntries(scope, fromDate, toDate);
      if (cancelled) return;
      if (!posted.ok) {
        setVolume({
          status: "error",
          message: posted.status === 403 ? "Activity is not available for this scope." : "Could not load activity for the chart.",
        });
      } else {
        setVolume({ status: "ready", data: posted.entries });
      }
    })();
    return () => {
      cancelled = true;
    };
  }, [fromDate, organizationId, rangeError, retryToken, scope, scopeStatus, toDate]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setApprovals(scopeStatus === "loading" ? { status: "loading" } : { status: "hidden" });
      return;
    }
    let cancelled = false;
    setApprovals({ status: "loading" });
    void getApprovals<SubmissionList>("/api/bff/approvals/pending", scope).then((result) => {
      if (cancelled) return;
      if (result.ok) {
        setApprovals({ status: "ready", data: result.data.submissions ?? [] });
      } else if (result.status === 403 || result.status === 404) {
        // Approvals are off for this person or organization: nothing to show.
        setApprovals({ status: "hidden" });
      } else {
        setApprovals({ status: "error", message: "Approvals could not be loaded." });
      }
    });
    return () => {
      cancelled = true;
    };
  }, [organizationId, retryToken, scope, scopeStatus]);

  function replaceDates(nextFrom: string, nextTo: string) {
    const params = new URLSearchParams(searchParams.toString());
    params.set("fromDate", nextFrom);
    params.set("toDate", nextTo);
    params.delete("page");
    router.replace(`${pathname}?${params.toString()}`);
  }

  function onPresetChange(next: DatePreset) {
    if (next === "custom") {
      setForceCustom(true);
      return;
    }
    setForceCustom(false);
    const range = presetRange(next, todayIsoDateOnly());
    replaceDates(range.from, range.to);
  }

  const directionByLedger = useMemo(() => {
    const map = new Map<string, LedgerSummary["direction"]>();
    if (ledgers.status !== "ready") return map;
    for (const ledger of ledgers.data) map.set(ledger.id, ledger.direction);
    return map;
  }, [ledgers]);

  const flow = useMemo(
    () => (volume.status === "ready" && ledgers.status === "ready" && !rangeError ? flowSeries(volume.data, directionByLedger, fromDate, toDate) : null),
    [directionByLedger, fromDate, ledgers.status, rangeError, toDate, volume],
  );

  // Newest first: by entry date, keeping the server's order (latest recorded first) within a day.
  const recentEntries = useMemo(() => {
    if (activity.status !== "ready") return [];
    return activity.data.entries
      .map((entry, index) => ({ entry, index }))
      .sort((a, b) => b.entry.entryDate.localeCompare(a.entry.entryDate) || a.index - b.index)
      .map((row) => row.entry);
  }, [activity]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization and businesses you are assigned to." />;
  }

  const summary = ledgers.status === "ready" ? summarizeLedgerBalances(ledgers.data) : null;
  const balanceLoad = ledgers.status === "ready" ? "ready" : ledgers.status;
  const balanceError = ledgers.status === "error" ? ledgers.message : undefined;
  const receivableMetric = dashboardSideMetric({ load: balanceLoad, summary, side: "receivable", errorMessage: balanceError });
  const payableMetric = dashboardSideMetric({ load: balanceLoad, summary, side: "payable", errorMessage: balanceError });
  const netMetric = dashboardSideMetric({ load: balanceLoad, summary, side: "net", errorMessage: balanceError });
  const unclassifiedNotice = summary ? unclassifiedPurposeNotice(summary.unclassifiedLedgerCount) : null;
  const priorWindow = rangeError ? null : previousPeriod(fromDate, toDate);
  const ledgerById = new Map(ledgers.status === "ready" ? ledgers.data.map((ledger) => [ledger.id, ledger]) : []);
  const scopePhrase = describeScope(org?.name, businessIds, businessNames);
  const showBusiness = businessIds.length !== 1;
  const activityHref = buildScopedHref("/activity", searchParams, fromDate, toDate);
  const exportHref = buildScopedHref("/reports", searchParams, fromDate, toDate, "export");

  const receivableNote = summary && receivableMetric.status === "ready" && receivableMetric.reason === "amount"
    ? `What customers owe you, across ${summary.receivableLedgerCount} ${summary.receivableLedgerCount === 1 ? "ledger" : "ledgers"}.`
    : undefined;
  const payableNote = summary && payableMetric.status === "ready" && payableMetric.reason === "amount"
    ? `What you owe suppliers, across ${summary.payableLedgerCount} ${summary.payableLedgerCount === 1 ? "ledger" : "ledgers"}.`
    : undefined;

  return (
    <div className={ov.dashboard}>
      <header className={ov.hero}>
        <div>
          <p className={ov.eyebrow}>{scopePhrase}</p>
          <h1 className={ov.title}>Overview</h1>
          <span className={ov.periodPill}>
            {formatDateOnly(fromDate)} – {formatDateOnly(toDate)}
          </span>
        </div>
        <div className={ov.heroActions}>
          <label>
            <span className="bl-sr-only">Date range</span>
            <select aria-label="Date range" value={preset} onChange={(event) => onPresetChange(event.target.value as DatePreset)}>
              <option value="month">This month</option>
              <option value="30d">Last 30 days</option>
              <option value="quarter">Last 3 months</option>
              <option value="year">This year</option>
              <option value="custom">Custom range</option>
            </select>
          </label>
          {preset === "custom" ? (
            <>
              <label>
                <span className="bl-sr-only">From date</span>
                <input type="date" aria-label="From date" value={fromDate} onChange={(event) => replaceDates(event.target.value, toDate)} />
              </label>
              <label>
                <span className="bl-sr-only">To date</span>
                <input type="date" aria-label="To date" value={toDate} onChange={(event) => replaceDates(fromDate, event.target.value)} />
              </label>
            </>
          ) : null}
          <Link className={styles.secondaryButton} href={exportHref}>
            Export
          </Link>
        </div>
      </header>

      {rangeError ? (
        <div className={styles.errorBox} role="alert">
          <p>{rangeError}</p>
        </div>
      ) : null}

      {unclassifiedNotice ? (
        <p className={styles.purposeNotice} role="status">
          {unclassifiedNotice}
        </p>
      ) : null}

      <section className={ov.kpis} aria-label="Summary">
        <BalanceKpi icon="receivable" tone={ov.kpiIn} label="To receive" metric={receivableMetric} note={receivableNote} />
        <BalanceKpi icon="payable" tone={ov.kpiOut} label="To pay" metric={payableMetric} note={payableNote} />
        <BalanceKpi
          icon="net"
          tone={ov.kpiNet}
          label="Net position"
          metric={netMetric}
          note={
            netMetric.status === "ready" && netMetric.reason === "amount"
              ? paiseToBigInt(netMetric.paise) < BigInt(0)
                ? "You owe more than you are owed."
                : "You are owed more than you owe."
              : undefined
          }
          extra={summary ? <SplitBar receivable={summary.receivablePaise} payable={summary.payablePaise} /> : null}
        />
        <Kpi
          icon="entries"
          tone={ov.kpiCount}
          label="Entries this period"
          state={activity}
          value={
            activity.status === "ready" ? (
              <>
                {activity.data.totalCount}
                {priorCount != null ? <CountDelta current={activity.data.totalCount} previous={priorCount} /> : null}
              </>
            ) : null
          }
          note={
            activity.status === "ready" && priorCount != null && priorWindow
              ? `${priorCount} in the previous period (${formatDateOnly(priorWindow.from)} – ${formatDateOnly(priorWindow.to)}).`
              : "Posted entries in the selected dates."
          }
        />
      </section>

      <div className={ov.insights}>
        <section className={ov.panel} aria-labelledby="activity-chart-heading">
          <div className={ov.panelHead}>
            <h2 id="activity-chart-heading" className={ov.panelTitle}>
              Money in &amp; out
            </h2>
            <Link className={ov.panelLink} href={activityHref}>
              Review activity →
            </Link>
          </div>
          {volume.status === "loading" || ledgers.status === "loading" ? (
            <div className={ov.skeletonBlock} aria-busy="true" aria-label="Loading activity chart" />
          ) : null}
          {volume.status === "error" ? (
            <p className={ov.inlineError} role="alert">
              {volume.message}
            </p>
          ) : null}
          {flow ? <FlowChart series={flow} /> : null}
        </section>
        <AttentionPanel
          approvals={approvals}
          ledgers={ledgers.status === "ready" ? ledgers.data : null}
          ledgersLoading={ledgers.status === "loading"}
        />
      </div>

      {ledgers.status === "ready" && ledgers.data.length > 0 ? (
        <TopBalances ledgers={ledgers.data} businessNames={businessNames} showBusiness={showBusiness} />
      ) : null}

      <section aria-labelledby="recent-activity-heading">
        <div className={ov.sectionHead}>
          <h2 id="recent-activity-heading" className={ov.sectionTitle}>
            Recent activity
          </h2>
          <Link className={ov.panelLink} href={activityHref}>
            View all activity →
          </Link>
        </div>
        {activity.status === "loading" ? <div className={ov.skeletonBlock} aria-busy="true" aria-label="Loading recent activity" /> : null}
        {activity.status === "error" ? (
          <div className={styles.errorBox} role="alert">
            <p>{activity.message}</p>
            <div className={styles.actions}>
              <button type="button" className={styles.secondaryButton} onClick={() => setRetryToken((value) => value + 1)}>
                Retry
              </button>
            </div>
          </div>
        ) : null}
        {activity.status === "ready" && recentEntries.length === 0 ? (
          <EmptyState title="No entries in this period" description="Posted entries for the selected businesses and dates will appear here." />
        ) : null}
        {recentEntries.length > 0 ? (
          <div className={styles.tableWrap}>
            <table className={`${styles.table} ${styles.stack} ${ov.activityTable}`}>
              <thead>
                <tr>
                  <th scope="col">Date</th>
                  <th scope="col">Description</th>
                  <th scope="col">Ledger</th>
                  {showBusiness ? <th scope="col">Business</th> : null}
                  <th scope="col">Type</th>
                  <th scope="col" className={styles.numeric}>
                    Amount
                  </th>
                </tr>
              </thead>
              <tbody>
                {recentEntries.map((entry) => {
                  const ledger = ledgerById.get(entry.ledgerId);
                  const businessName = ledger ? businessNames.get(ledger.businessId) : undefined;
                  const type = entryTypePresentation(entry.entryEvent, ledger?.direction ?? null, entry.reversesEntryId);
                  const typeClass = type.tone === "debit" ? styles.typeDebit : type.tone === "credit" ? styles.typeCredit : styles.typeNeutral;
                  const flowDir = cashDirection(entry.entryEvent, entry.reversesEntryId);
                  return (
                    <tr key={entry.entryId}>
                      <td data-label="Date" className={ov.dateCell}>
                        {formatDateOnly(entry.entryDate)}
                      </td>
                      <td data-label="Description">
                        <div className={ov.descCell}>
                          <span
                            className={`${ov.eventDot} ${flowDir === "in" ? ov.eventDotIn : flowDir === "out" ? ov.eventDotOut : ov.eventDotNeutral}`}
                            aria-hidden="true"
                          >
                            {flowDir === "in" ? "↙" : flowDir === "out" ? "↗" : "•"}
                          </span>
                          <span className={ov.descText}>
                            <Link href={`/ledgers/${entry.ledgerId}/entries/${entry.entryId}`}>{entry.description}</Link>
                            <span>
                              {eventActivityLabel(entry.entryEvent)}
                              {entry.reference ? ` · ${entry.reference}` : ""}
                            </span>
                          </span>
                        </div>
                      </td>
                      <td data-label="Ledger">
                        {ledger ? (
                          <>
                            <Link className={ov.ledgerLink} href={`/ledgers/${ledger.id}`}>
                              {ledger.displayName}
                            </Link>
                            <span className={ov.ledgerPurpose}>
                              {ledger.direction === "RECEIVABLE" ? "Customer" : ledger.direction === "PAYABLE" ? "Supplier" : "Unclassified"}
                            </span>
                          </>
                        ) : (
                          <span aria-label="Ledger unavailable">—</span>
                        )}
                      </td>
                      {showBusiness ? (
                        <td data-label="Business">
                          {businessName ? <span className={styles.chip}>{businessName}</span> : <span aria-label="Business unavailable">—</span>}
                        </td>
                      ) : null}
                      <td data-label="Type">
                        <span className={typeClass}>{type.label}</span>
                      </td>
                      <td data-label="Amount" className={ov.amountCell}>
                        <MoneyText paise={entry.amountPaise} />
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        ) : null}
      </section>
    </div>
  );
}

/** Whether an entry moves cash in (receipt) or out (payment); other events are neutral. */
function cashDirection(event: string, reversesEntryId: string | null): "in" | "out" | null {
  if (reversesEntryId) return null;
  if (event === "RECEIPT") return "in";
  if (event === "PAYMENT") return "out";
  return null;
}

function SplitBar({ receivable, payable }: { receivable: string; payable: string }) {
  const r = paiseToBigInt(receivable);
  const p = paiseToBigInt(payable);
  const rPos = r > BigInt(0) ? r : BigInt(0);
  const pPos = p > BigInt(0) ? p : BigInt(0);
  const total = rPos + pPos;
  if (total === BigInt(0)) return null;
  const share = Number((rPos * BigInt(1000)) / total) / 10;
  return (
    <div className={ov.split} role="img" aria-label={`Receivable is ${share}% of combined outstanding balances`}>
      {share > 0 ? <span className={ov.splitIn} style={{ width: `${share}%` }} /> : null}
      {share < 100 ? <span className={ov.splitOut} style={{ width: `${100 - share}%` }} /> : null}
    </div>
  );
}

function CountDelta({ current, previous }: { current: number; previous: number }) {
  const delta = current - previous;
  const cls = delta > 0 ? ov.deltaUp : delta < 0 ? ov.deltaDown : ov.deltaFlat;
  const text = delta === 0 ? "no change" : `${delta > 0 ? "▲" : "▼"} ${Math.abs(delta)}`;
  return (
    <span className={`${ov.delta} ${cls}`} aria-label={delta === 0 ? "Same as the previous period" : `${Math.abs(delta)} ${delta > 0 ? "more" : "fewer"} than the previous period`}>
      {text}
    </span>
  );
}

function BalanceKpi({
  icon,
  tone,
  label,
  metric,
  note,
  extra,
}: {
  icon: "receivable" | "payable" | "net";
  tone: string;
  label: string;
  metric: DashboardSideMetric;
  note?: string;
  extra?: ReactNode;
}) {
  const value =
    metric.status === "ready" ? icon === "net" ? <NetAmount paise={metric.paise} /> : <MoneyText paise={metric.paise} /> : null;
  const resolvedNote =
    metric.status === "unavailable" ? metric.message : metric.status === "ready" ? (note ?? metric.caption) : "Loading balances for this scope.";
  return (
    <Kpi
      icon={icon}
      tone={tone}
      label={label}
      state={metric.status === "loading" ? { status: "loading" } : metric.status === "unavailable" ? { status: "error", message: metric.message } : { status: "ready", data: null }}
      value={value}
      note={resolvedNote}
      extra={metric.status === "ready" ? extra : null}
    />
  );
}

function Kpi({
  icon,
  tone,
  label,
  state,
  value,
  note,
  extra,
}: {
  icon: "receivable" | "payable" | "net" | "entries";
  tone: string;
  label: string;
  state: LoadState<unknown>;
  value: ReactNode;
  note: string;
  extra?: ReactNode;
}) {
  return (
    <article className={`${ov.kpi} ${tone}`}>
      <div className={ov.kpiTop}>
        <span className={ov.kpiIcon}>
          <MetricIcon name={icon} />
        </span>
        <p className={ov.kpiLabel}>{label}</p>
      </div>
      {state.status === "loading" ? (
        <div className={ov.kpiSkeleton} aria-busy="true">
          <span className="bl-sr-only">Loading {label}</span>
        </div>
      ) : null}
      {state.status === "error" ? <p className={ov.kpiValue}>Unavailable</p> : null}
      {state.status === "ready" ? <p className={ov.kpiValue}>{value}</p> : null}
      {extra}
      <p className={ov.kpiNote}>{state.status === "error" ? state.message : note}</p>
    </article>
  );
}

function NetAmount({ paise }: { paise: string }) {
  const amount = paiseToBigInt(paise);
  const className = amount > BigInt(0) ? ov.positive : amount < BigInt(0) ? ov.negative : undefined;
  const direction = amount > BigInt(0) ? "Positive net position" : amount < BigInt(0) ? "Negative net position" : "Net position is zero";
  return (
    <span className={className}>
      <span className="bl-sr-only">{direction}. </span>
      <MoneyText paise={paise} />
    </span>
  );
}

const VOLUME_PAGE_SIZE = 100;

async function loadPostedEntries(
  scope: { organizationId: string | null; businessIds: string[] },
  fromDate: string,
  toDate: string,
): Promise<{ ok: true; entries: EntrySearchRow[] } | { ok: false; status: number }> {
  const entries: EntrySearchRow[] = [];
  let page = 0;
  let total = 0;
  do {
    const params = new URLSearchParams({
      fromDate,
      toDate,
      page: String(page),
      size: String(VOLUME_PAGE_SIZE),
    });
    const result = await fetchFinancialJson<EntrySearchResponse>(`/api/bff/financial/reports/entries?${params.toString()}`, scope);
    if (!result.ok) return result;
    entries.push(...result.data.entries);
    total = result.data.totalCount;
    page += 1;
  } while (entries.length < total && page < 10);
  return { ok: true, entries };
}

function describeScope(organizationName: string | undefined, businessIds: string[], businessNames: Map<string, string>): string {
  if (!organizationName) {
    return "Choose an organization";
  }
  if (businessIds.length === 0) {
    return `${organizationName} · All businesses`;
  }
  const names = businessIds.map((id) => businessNames.get(id) ?? "Selected business");
  return `${organizationName} · ${names.join(", ")}`;
}

function buildScopedHref(path: string, searchParams: URLSearchParams, fromDate: string, toDate: string, tab?: string): string {
  const params = new URLSearchParams();
  const org = searchParams.get("org");
  const business = searchParams.get("business");
  if (org) params.set("org", org);
  if (business) params.set("business", business);
  if (tab) params.set("tab", tab);
  params.set("fromDate", fromDate);
  params.set("toDate", toDate);
  return `${path}?${params.toString()}`;
}
