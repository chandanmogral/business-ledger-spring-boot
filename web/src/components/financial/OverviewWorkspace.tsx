/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { MetricIcon } from "@/components/shell/icons";
import { EmptyState } from "@/components/ui/EmptyState";
import { fetchFinancialJson, fetchLedgerList } from "@/lib/client/financial-fetch";
import { formatDateOnly, isIsoDateOnly, todayIsoDateOnly, validateDateRange } from "@/lib/dates";
import {
  barHeightPercent,
  monthlyPostedVolume,
  volumeMaxPaise,
  type MonthVolume,
} from "@/lib/financial/activity-volume";
import { entryTypePresentation } from "@/lib/financial/entry-presentation";
import {
  countChangeLabel,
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
import { formatInrFromPaise, paiseToBigInt } from "@/lib/money";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";

type LoadState<T> = { status: "loading" } | { status: "error"; message: string } | { status: "ready"; data: T };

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
    const recentParams = new URLSearchParams({ fromDate, toDate, page: "0", size: "8" });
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

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization and businesses you are assigned to." />;
  }

  const summary = ledgers.status === "ready" ? summarizeLedgerBalances(ledgers.data) : null;
  const balanceLoad = ledgers.status === "ready" ? "ready" : ledgers.status;
  const balanceError = ledgers.status === "error" ? ledgers.message : undefined;
  const receivableMetric = dashboardSideMetric({
    load: balanceLoad,
    summary,
    side: "receivable",
    errorMessage: balanceError,
  });
  const payableMetric = dashboardSideMetric({
    load: balanceLoad,
    summary,
    side: "payable",
    errorMessage: balanceError,
  });
  const netMetric = dashboardSideMetric({
    load: balanceLoad,
    summary,
    side: "net",
    errorMessage: balanceError,
  });
  const unclassifiedNotice = summary ? unclassifiedPurposeNotice(summary.unclassifiedLedgerCount) : null;
  const volumeMonths = volume.status === "ready" ? monthlyPostedVolume(volume.data, directionByLedger) : [];
  const priorWindow = rangeError ? null : previousPeriod(fromDate, toDate);
  const ledgerById = new Map(ledgers.status === "ready" ? ledgers.data.map((ledger) => [ledger.id, ledger]) : []);
  const scopePhrase = describeScope(org?.name, businessIds, businessNames);
  const activityHref = buildScopedHref("/activity", searchParams, fromDate, toDate);
  const exportHref = buildScopedHref("/reports", searchParams, fromDate, toDate, "export");

  return (
    <div className={styles.page}>
      <header className={styles.pageHeader}>
        <div>
          <h1 className={styles.heading}>Overview</h1>
          <p className={styles.subheading}>
            {scopePhrase} Balances are current outstanding amounts grouped by ledger purpose. Entries and recent activity use{" "}
            {formatDateOnly(fromDate)} to {formatDateOnly(toDate)}.
          </p>
        </div>
        <div className={styles.pageHeaderActions}>
          <label>
            <span className="bl-sr-only">Date range</span>
            <select
              aria-label="Date range"
              value={preset}
              onChange={(event) => onPresetChange(event.target.value as DatePreset)}
            >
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
                <input
                  type="date"
                  aria-label="From date"
                  value={fromDate}
                  onChange={(event) => replaceDates(event.target.value, toDate)}
                />
              </label>
              <label>
                <span className="bl-sr-only">To date</span>
                <input
                  type="date"
                  aria-label="To date"
                  value={toDate}
                  onChange={(event) => replaceDates(fromDate, event.target.value)}
                />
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
      <section className={styles.summaryGrid} aria-label="Summary">
        <BalanceMetricCard icon="receivable" label="Total receivable" metric={receivableMetric} />
        <BalanceMetricCard icon="payable" label="Total payable" metric={payableMetric} />
        <BalanceMetricCard icon="net" label="Net position" metric={netMetric} />
        <MetricCard
          icon="entries"
          label="Entries in period"
          state={activity}
          value={activity.status === "ready" ? <span>{activity.data.totalCount}</span> : null}
          note={
            activity.status === "ready" && priorCount != null && priorWindow
              ? `${countChangeLabel(activity.data.totalCount, priorCount)} (${formatDateOnly(priorWindow.from)} to ${formatDateOnly(priorWindow.to)}).`
              : "Posted entries in the selected dates."
          }
        />
      </section>

      <div className={styles.insightGrid}>
        <section className={styles.panel} aria-labelledby="activity-chart-heading">
          <h2 id="activity-chart-heading" className={styles.panelTitle}>
            Activity over time
          </h2>
          {volume.status === "loading" || ledgers.status === "loading" ? (
            <div className={styles.skeleton} aria-busy="true" aria-label="Loading activity chart" />
          ) : null}
          {volume.status === "error" ? (
            <p className={styles.panelBody} role="alert">
              {volume.message}
            </p>
          ) : null}
          {volume.status === "ready" && ledgers.status === "ready" && volumeMonths.length === 0 ? (
            <p className={styles.panelBody}>No posted amounts in this period. Openings and reversals are not included in this chart.</p>
          ) : null}
          {volume.status === "ready" && ledgers.status === "ready" && volumeMonths.length > 0 ? (
            <ActivityChart months={volumeMonths} />
          ) : null}
          <p className={styles.panelBody}>
            <Link className={styles.linkButton} href={activityHref}>
              Review activity for this period
            </Link>
          </p>
        </section>
        <section className={styles.panel} aria-labelledby="attention-heading">
          <h2 id="attention-heading" className={styles.panelTitle}>
            Needs attention
          </h2>
          {ledgers.status === "loading" ? <div className={styles.skeleton} aria-busy="true" aria-label="Loading items that need attention" /> : null}
          {ledgers.status === "error" ? (
            <p className={styles.panelBody} role="alert">
              {ledgers.message}
            </p>
          ) : null}
          {ledgers.status === "ready" ? (
            <p className={styles.attentionEmpty}>
              Nothing is waiting. Due dates are not recorded, and posted entries do not have a separate review state.
            </p>
          ) : null}
        </section>
      </div>

      <section aria-labelledby="recent-activity-heading">
        <div className={styles.sectionHeader}>
          <h2 id="recent-activity-heading" className={styles.heading}>
            Recent activity
          </h2>
          <Link className={styles.linkButton} href={activityHref}>
            View all activity
          </Link>
        </div>
        {activity.status === "loading" ? <div className={styles.skeleton} aria-busy="true" aria-label="Loading recent activity" /> : null}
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
        {activity.status === "ready" && activity.data.entries.length === 0 ? (
          <EmptyState title="No entries in this period" description="Posted entries for the selected businesses and dates will appear here." />
        ) : null}
        {activity.status === "ready" && activity.data.entries.length > 0 ? (
          <div className={styles.tableWrap}>
            <table className={`${styles.table} ${styles.stack}`}>
              <thead>
                <tr>
                  <th scope="col">Date</th>
                  <th scope="col">Description</th>
                  <th scope="col">Business</th>
                  <th scope="col" className={styles.numeric}>
                    Amount
                  </th>
                  <th scope="col">Type</th>
                </tr>
              </thead>
              <tbody>
                {activity.data.entries.map((entry) => {
                  const ledger = ledgerById.get(entry.ledgerId);
                  const businessName = ledger ? businessNames.get(ledger.businessId) : undefined;
                  const type = entryTypePresentation(entry.entryEvent, ledger?.direction ?? null, entry.reversesEntryId);
                  const typeClass =
                    type.tone === "debit" ? styles.typeDebit : type.tone === "credit" ? styles.typeCredit : styles.typeNeutral;
                  return (
                    <tr key={entry.entryId}>
                      <td data-label="Date">{formatDateOnly(entry.entryDate)}</td>
                      <td data-label="Description">
                        <Link className={styles.linkButton} href={`/ledgers/${entry.ledgerId}/entries/${entry.entryId}`}>
                          {entry.description}
                        </Link>
                      </td>
                      <td data-label="Business">
                        {businessName ? <span className={styles.chip}>{businessName}</span> : <span aria-label="Business unavailable">—</span>}
                      </td>
                      <td data-label="Amount" className={styles.numeric}>
                        <MoneyText paise={entry.amountPaise} />
                      </td>
                      <td data-label="Type">
                        <span className={typeClass}>{type.label}</span>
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

function BalanceMetricCard({
  icon,
  label,
  metric,
}: {
  icon: "receivable" | "payable" | "net";
  label: string;
  metric: DashboardSideMetric;
}) {
  const value =
    metric.status === "ready" ? (
      icon === "net" ? (
        <NetAmount paise={metric.paise} />
      ) : (
        <MoneyText paise={metric.paise} />
      )
    ) : metric.status === "unavailable" ? (
      "Unavailable"
    ) : null;
  const note =
    metric.status === "unavailable"
      ? metric.message
      : metric.status === "ready"
        ? metric.caption
        : "Loading balances for this scope.";
  return (
    <MetricCard
      icon={icon}
      label={label}
      state={metric.status === "loading" ? { status: "loading" } : metric.status === "unavailable" ? { status: "error", message: metric.message } : { status: "ready", data: null }}
      value={value}
      note={note}
    />
  );
}

function MetricCard({
  icon,
  label,
  state,
  value,
  note,
}: {
  icon: "receivable" | "payable" | "net" | "entries";
  label: string;
  state: LoadState<unknown>;
  value: ReactNode;
  note: string;
}) {
  const iconClass = [
    styles.metricIcon,
    icon === "payable" ? styles.metricIconPayable : "",
    icon === "net" ? styles.metricIconNet : "",
    icon === "entries" ? styles.metricIconEntries : "",
  ]
    .filter(Boolean)
    .join(" ");
  return (
    <article className={styles.metricCard}>
      <div className={styles.metricTop}>
        <span className={iconClass}>
          <MetricIcon name={icon} />
        </span>
        <p className={styles.balanceLabel}>{label}</p>
      </div>
      {state.status === "loading" ? (
        <div className={styles.metricSkeleton} aria-busy="true">
          <span className="bl-sr-only">Loading {label}</span>
        </div>
      ) : null}
      {state.status === "error" ? <p className={styles.balanceValue}>Unavailable</p> : null}
      {state.status === "ready" ? <p className={styles.balanceValue}>{value}</p> : null}
      <p className={styles.metricNote}>{state.status === "error" ? state.message : note}</p>
    </article>
  );
}

function NetAmount({ paise }: { paise: string }) {
  const amount = paiseToBigInt(paise);
  const className = amount > BigInt(0) ? styles.amountPositive : amount < BigInt(0) ? styles.amountNegative : undefined;
  const direction = amount > BigInt(0) ? "Positive net position" : amount < BigInt(0) ? "Negative net position" : "Net position is zero";
  return (
    <span className={className}>
      <span className="bl-sr-only">{direction}. </span>
      <MoneyText paise={paise} />
    </span>
  );
}

function ActivityChart({ months }: { months: MonthVolume[] }) {
  const max = volumeMaxPaise(months);
  const summary = months
    .map(
      (month) =>
        `${month.label}: receivable ${formatInrFromPaise(month.receivablePaise)}, payable ${formatInrFromPaise(month.payablePaise)}`,
    )
    .join(". ");
  return (
    <>
      <div className={styles.chartLegend}>
        <span>
          <i className={`${styles.legendSwatch} ${styles.legendReceivable}`} /> Receivable ledgers
        </span>
        <span>
          <i className={`${styles.legendSwatch} ${styles.legendPayable}`} /> Payable ledgers
        </span>
      </div>
      <p className={styles.panelBody}>
        Posted amounts by month. Openings and reversals are left out. This is activity volume, not the outstanding balance.
      </p>
      <div className={styles.chart} role="img" aria-label={`Activity over time. ${summary}`}>
        {months.map((month) => (
          <div key={month.month} className={styles.chartColumn}>
            <div className={styles.chartBars}>
              <div
                className={`${styles.chartBar} ${styles.barReceivable}`}
                style={{ height: `${barHeightPercent(month.receivablePaise, max)}%` }}
              />
              <div
                className={`${styles.chartBar} ${styles.barPayable}`}
                style={{ height: `${barHeightPercent(month.payablePaise, max)}%` }}
              />
            </div>
            <span className={styles.chartLabel}>{month.label}</span>
          </div>
        ))}
      </div>
    </>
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

function describeScope(
  organizationName: string | undefined,
  businessIds: string[],
  businessNames: Map<string, string>,
): string {
  if (!organizationName) {
    return "Choose an organization you can access.";
  }
  if (businessIds.length === 0) {
    return `All businesses you can access in ${organizationName}.`;
  }
  const names = businessIds.map((id) => businessNames.get(id) ?? "Selected business");
  if (names.length === 1) {
    return `${names[0]} in ${organizationName}.`;
  }
  return `${names.join(", ")} in ${organizationName}.`;
}

function buildScopedHref(
  path: string,
  searchParams: URLSearchParams,
  fromDate: string,
  toDate: string,
  tab?: string,
): string {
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
