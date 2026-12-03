/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import type { OverviewResponse } from "@/lib/financial/types";
import { ScopeContextBanner } from "./ScopeContextBanner";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";
import { formatDateOnly } from "@/lib/dates";
import { EmptyState } from "@/components/ui/EmptyState";

export function OverviewWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(
    () => ({ organizationId, businessIds }),
  [organizationId, businessIds]);
  const [overview, setOverview] = useState<OverviewResponse | null>(null);
  const [recent, setRecent] = useState<Array<{ entryId: string; ledgerId: string; entryDate: string; description: string; amountPaise: string | null }>>([]);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const businessNames = useMemo(() => {
    const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
    if (!org) return new Map<string, string>();
    return new Map(org.businesses.map((business) => [business.businessId, business.name]));
  }, [accessContext.organizations, organizationId]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setOverview(null);
      setRecent([]);
      setLoading(scopeStatus === "loading");
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    setOverview(null);
    setRecent([]);
    void (async () => {
      const result = await fetchFinancialJson<OverviewResponse>("/api/bff/financial/overview", scope);
      if (cancelled) return;
      if (!result.ok) {
        setError(result.status === 403 ? "You do not have access to this scope." : "Could not load overview.");
        setLoading(false);
        return;
      }
      setOverview(result.data);
      const toDate = new Date();
      const from = new Date(toDate);
      from.setDate(from.getDate() - 14);
      const fmt = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
      const searchParams = new URLSearchParams({
        fromDate: fmt(from),
        toDate: fmt(toDate),
        page: "0",
        size: "8",
      });
      const recentUrl = `/api/bff/financial/reports/entries?${searchParams.toString()}`;
      const recentResult = await fetchFinancialJson<{ entries: Array<{ entryId: string; ledgerId: string; entryDate: string; description: string; amountPaise: string | null }> }>(
        recentUrl,
        scope,
      );
      if (!cancelled && recentResult.ok) {
        setRecent(recentResult.data.entries);
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [scope, scopeStatus, organizationId]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization and businesses you are assigned to." />;
  }

  return (
    <div className={styles.page}>
      <header>
        <h1 className={styles.heading}>Overview</h1>
        <p className={styles.subheading}>Read-only balances from the server for your selected scope.</p>
      </header>
      <ScopeContextBanner />
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading overview" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
          <div className={styles.actions}>
            <button type="button" className={styles.secondaryButton} onClick={() => window.location.reload()}>
              Retry
            </button>
          </div>
        </div>
      )}
      {!loading && !error && overview && (
        <>
          <div className={styles.cardGrid}>
            <article className={styles.card}>
              <p className={styles.balanceLabel}>Total balance</p>
              <p className={styles.balanceValue}>
                <MoneyText paise={overview.totalBalancePaise} />
              </p>
            </article>
            <article className={styles.card}>
              <p className={styles.balanceLabel}>Ledgers in scope</p>
              <p className={styles.balanceValue}>{overview.ledgers.length}</p>
            </article>
          </div>
          {overview.ledgers.length === 0 ? (
            <EmptyState title="No ledgers" description="There are no ledgers in the selected business scope." />
          ) : (
            <div className={styles.tableWrap}>
              <table className={styles.table}>
                <thead>
                  <tr>
                    <th scope="col">Ledger</th>
                    <th scope="col">Business</th>
                    <th scope="col">Balance</th>
                  </tr>
                </thead>
                <tbody>
                  {overview.ledgers.map((ledger) => (
                    <tr key={ledger.ledgerId}>
                      <td>
                        <Link className={styles.linkButton} href={`/ledgers/${ledger.ledgerId}`}>
                          {ledger.displayName}
                        </Link>
                      </td>
                      <td>{businessNames.get(ledger.businessId) ?? ledger.businessId}</td>
                      <td>
                        <MoneyText paise={ledger.balancePaise} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {recent.length > 0 && (
            <section aria-labelledby="recent-activity-heading">
              <h2 id="recent-activity-heading" className={styles.heading}>
                Recent activity
              </h2>
              <p className={styles.subheading}>Last 14 days (filtered by your business selection).</p>
              <div className={styles.tableWrap}>
                <table className={styles.table}>
                  <thead>
                    <tr>
                      <th scope="col">Date</th>
                      <th scope="col">Description</th>
                      <th scope="col">Amount</th>
                    </tr>
                  </thead>
                  <tbody>
                    {recent.map((entry) => (
                      <tr key={entry.entryId}>
                        <td>{formatDateOnly(entry.entryDate)}</td>
                        <td>
                          <Link className={styles.linkButton} href={`/ledgers/${entry.ledgerId}/entries/${entry.entryId}`}>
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
            </section>
          )}
        </>
      )}
    </div>
  );
}

