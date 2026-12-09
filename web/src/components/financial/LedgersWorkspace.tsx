/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchLedgerList } from "@/lib/client/financial-fetch";
import { ledgerPurposeTag } from "@/lib/financial/ledger-purpose";
import type { LedgerSummary } from "@/lib/financial/types";
import { MoneyText } from "./MoneyText";
import styles from "./LedgerWorkspace.module.css";
import { EmptyState } from "@/components/ui/EmptyState";

export function LedgersWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const [ledgers, setLedgers] = useState<LedgerSummary[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [query, setQuery] = useState("");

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
      const result = await fetchLedgerList<LedgerSummary[]>(scope);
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
    const normalizedQuery = query.trim().toLocaleLowerCase();
    for (const ledger of ledgers) {
      if (normalizedQuery && !ledger.displayName.toLocaleLowerCase().includes(normalizedQuery)) continue;
      const key = ledger.businessId;
      const list = map.get(key) ?? [];
      list.push(ledger);
      map.set(key, list);
    }
    return [...map.entries()].sort((a, b) =>
      (businessNames.get(a[0]) ?? a[0]).localeCompare(businessNames.get(b[0]) ?? b[0]),
    );
  }, [ledgers, businessNames, query]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No access" description="Choose businesses you can access." />;
  }

  return (
    <div className={styles.page}>
      <header className={styles.pageHeader}>
        <div>
          <h1 className={styles.heading}>Ledgers</h1>
          <p className={styles.subheading}>Customer and supplier balances</p>
        </div>
        <label className={styles.searchField} htmlFor="ledger-list-search">
          <span>Search ledgers</span>
          <input
            id="ledger-list-search"
            type="search"
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            placeholder="Search by name"
            autoComplete="off"
          />
        </label>
      </header>
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading ledgers" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {!loading && !error && ledgers.length === 0 && (
        <EmptyState title="No ledgers yet" description="Ledgers you add will appear here." />
      )}
      {!loading && !error && ledgers.length > 0 && grouped.length === 0 && (
        <div className={styles.emptySearch}>
          <h2>No matching ledgers</h2>
          <p>Try another name.</p>
          <button type="button" className={styles.secondaryButton} onClick={() => setQuery("")}>Clear search</button>
        </div>
      )}
      {!loading &&
        !error &&
        grouped.map(([businessId, rows]) => (
          <section key={businessId} className={styles.businessSection} aria-labelledby={`business-${businessId}`}>
            <h2 id={`business-${businessId}`} className={styles.businessHeading}>
              {businessNames.get(businessId) ?? businessId}
              <span>{rows.length} {rows.length === 1 ? "ledger" : "ledgers"}</span>
            </h2>
            <div className={styles.ledgerList}>
              {rows.map((ledger) => (
                <article key={ledger.id} className={styles.ledgerRow}>
                  <div className={styles.ledgerIdentity}>
                    <Link className={styles.ledgerName} href={`/ledgers/${encodeURIComponent(ledger.id)}`}>
                      {ledger.displayName}
                    </Link>
                    <span className={styles.purposeTag}>{ledgerPurposeTag(ledger.direction)}</span>
                  </div>
                  <div className={styles.ledgerBalance}>
                    <span>Balance</span>
                    <strong><MoneyText paise={ledger.balancePaise} /></strong>
                  </div>
                  <Link className={styles.secondaryButton} href={`/ledgers/${encodeURIComponent(ledger.id)}`}>
                    Open ledger
                  </Link>
                </article>
              ))}
            </div>
          </section>
        ))}
    </div>
  );
}
