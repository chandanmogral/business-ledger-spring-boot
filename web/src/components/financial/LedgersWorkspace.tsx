/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import type { LedgerSummary } from "@/lib/financial/types";
import { ScopeContextBanner } from "./ScopeContextBanner";
import { MoneyText } from "./MoneyText";
import styles from "./FinancialLayout.module.css";
import { EmptyState } from "@/components/ui/EmptyState";

export function LedgersWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const [ledgers, setLedgers] = useState<LedgerSummary[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const businessNames = useMemo(() => {
    const org = accessContext.organizations.find((item) => item.organizationId === organizationId);
    if (!org) return new Map<string, string>();
    return new Map(org.businesses.map((business) => [business.businessId, business.name]));
  }, [accessContext.organizations, organizationId]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setLedgers([]);
      setLoading(scopeStatus === "loading");
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    setLedgers([]);
    void (async () => {
      const result = await fetchFinancialJson<LedgerSummary[]>("/api/bff/financial/ledgers", scope);
      if (cancelled) return;
      if (!result.ok) {
        setError(result.status === 403 ? "You do not have access to this scope." : "Could not load ledgers.");
      } else {
        setLedgers(result.data);
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [scope, scopeStatus, organizationId]);

  const grouped = useMemo(() => {
    const map = new Map<string, LedgerSummary[]>();
    for (const ledger of ledgers) {
      const key = ledger.businessId;
      const list = map.get(key) ?? [];
      list.push(ledger);
      map.set(key, list);
    }
    return [...map.entries()].sort((a, b) =>
      (businessNames.get(a[0]) ?? a[0]).localeCompare(businessNames.get(b[0]) ?? b[0]),
    );
  }, [ledgers, businessNames]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="Access denied" description="Choose an organization and businesses you are assigned to." />;
  }

  return (
    <div className={styles.page}>
      <header>
        <h1 className={styles.heading}>Businesses &amp; ledgers</h1>
        <p className={styles.subheading}>Grouped by business. Balances and access come from the server.</p>
      </header>
      <ScopeContextBanner />
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading ledgers" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {!loading && !error && ledgers.length === 0 && (
        <EmptyState title="No ledgers" description="No ledgers are visible in the selected business scope." />
      )}
      {!loading &&
        !error &&
        grouped.map(([businessId, rows]) => (
          <section key={businessId} aria-labelledby={`business-${businessId}`}>
            <h2 id={`business-${businessId}`} className={styles.heading}>
              {businessNames.get(businessId) ?? businessId}
            </h2>
            <div className={styles.tableWrap}>
              <table className={styles.table}>
                <thead>
                  <tr>
                    <th scope="col">Ledger</th>
                    <th scope="col">Direction</th>
                    <th scope="col">Balance</th>
                  </tr>
                </thead>
                <tbody>
                  {rows.map((ledger) => (
                    <tr key={ledger.id}>
                      <td>
                        <Link className={styles.linkButton} href={`/ledgers/${ledger.id}`}>
                          {ledger.displayName}
                        </Link>
                        {ledger.businessLabel ? ` (${ledger.businessLabel})` : null}
                      </td>
                      <td>{ledger.direction === "RECEIVABLE" ? "Receivable" : "Payable"}</td>
                      <td>
                        <MoneyText paise={ledger.balancePaise} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </section>
        ))}
    </div>
  );
}