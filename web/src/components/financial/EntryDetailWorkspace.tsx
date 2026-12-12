/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import { eventChoiceLabel } from "@/lib/financial/event-types";
import type { LedgerEntryDetail, LedgerSummary } from "@/lib/financial/types";
import { EntryReversalPanel } from "./EntryReversalPanel";
import { MoneyText } from "./MoneyText";
import styles from "./LedgerWorkspace.module.css";
import { formatDateOnly } from "@/lib/dates";
import { EmptyState } from "@/components/ui/EmptyState";
import { getApprovals } from "@/lib/client/approvals-client";
import { describeRule, type Submission } from "@/lib/approvals/types";
import { ApprovalTimeline } from "@/components/approvals/ApprovalTimeline";

type Props = {
  ledgerId: string;
  entryId: string;
};

export function EntryDetailWorkspace({ ledgerId, entryId }: Props) {
  const { organizationId, businessIds, scopeStatus } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const [entry, setEntry] = useState<LedgerEntryDetail | null>(null);
  const [ledger, setLedger] = useState<LedgerSummary | null>(null);
  const [approval, setApproval] = useState<Submission | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      setEntry(null);
      setLoading(scopeStatus === "loading");
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    setApproval(null);
    void (async () => {
      const result = await fetchFinancialJson<LedgerEntryDetail>(
        `/api/bff/financial/ledgers/${ledgerId}/entries/${entryId}`,
        scope,
      );
      if (cancelled) return;
      if (!result.ok) {
        setError(result.status === 403 ? "You do not have access to this entry." : "Could not load entry.");
      } else {
        setEntry(result.data);
        const [ledgerResult, approvalResult] = await Promise.all([
          fetchFinancialJson<LedgerSummary>(`/api/bff/financial/ledgers/${ledgerId}`, scope),
          getApprovals<{ submission: Submission | null }>(
            `/api/bff/financial/ledgers/${ledgerId}/entries/${entryId}/approval`,
            scope,
          ),
        ]);
        if (!cancelled && ledgerResult.ok) {
          setLedger(ledgerResult.data);
        }
        // Optional: entries posted directly have no thread, and a failed read just leaves the section out.
        if (!cancelled && approvalResult.ok) {
          setApproval(approvalResult.data.submission);
        }
      }
      setLoading(false);
    })();
    return () => {
      cancelled = true;
    };
  }, [scope, scopeStatus, organizationId, ledgerId, entryId]);

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No access" description="This entry is outside your selected businesses." />;
  }

  return (
    <div className={styles.page}>
      <Link className={styles.backLink} href={`/ledgers/${encodeURIComponent(ledgerId)}`}>
        ← Back to ledger
      </Link>
      {loading && <div className={styles.skeleton} aria-busy="true" aria-label="Loading entry" />}
      {error && (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      )}
      {entry && (
        <>
          <header>
            <h1 className={styles.entryHeading}>{entry.description}</h1>
            <p className={styles.entryMeta}>
              {formatDateOnly(entry.entryDate)} · {entry.entryEvent.startsWith("TRANSFER")
                ? "Transfer"
                : eventChoiceLabel(entry.entryEvent)}
              {entry.reference ? ` · Ref ${entry.reference}` : ""}
            </p>
          </header>
          <div className={styles.entryAmount}>
            <span>Amount</span>
            <strong>
              <MoneyText paise={entry.amountPaise} />
            </strong>
          </div>
          {approval ? <ApprovalDetails submission={approval} /> : null}
          <details className={styles.accountingDetails}>
            <summary>Accounting details</summary>
            <p className={styles.accountingHint}>
              Every entry is recorded twice, as a debit to one account and an equal credit to another, so the books
              always balance.
            </p>
            <EntryLinesTable lines={entry.lines} />
          </details>
          {ledger && <EntryReversalPanel ledgerId={ledgerId} entry={entry} ledgerCapabilities={ledger.capabilities} scope={scope} />}
        </>
      )}
    </div>
  );
}

function formatWhen(iso: string | null): string {
  if (!iso) return "";
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleString("en-IN", { day: "numeric", month: "short", year: "numeric", hour: "numeric", minute: "2-digit" });
}

/** Who sent the entry, what happened on the way, and who approved it. */
function ApprovalDetails({ submission: s }: { submission: Submission }) {
  const namedCount = s.policy.approverSource === "CUSTOM" ? s.progress.businessApprovers.length : 0;
  return (
    <section className={styles.approvalDetails} aria-labelledby="entry-approval-heading">
      <h2 id="entry-approval-heading">Approval details</h2>
      <dl className={styles.approvalSummary}>
        <div>
          <dt>Sent by</dt>
          <dd>
            {s.submittedByDisplayName ?? "A team member"}
            <span>{formatWhen(s.submittedAt)}</span>
          </dd>
        </div>
        <div>
          <dt>Approved by</dt>
          <dd>
            {s.decidedByDisplayName ?? "—"}
            <span>{formatWhen(s.decidedAt)}</span>
          </dd>
        </div>
        <div>
          <dt>Rule</dt>
          <dd>
            {describeRule(s.policy, namedCount)}
            {s.revision > 1 ? <span>Approved on version {s.revision}</span> : null}
          </dd>
        </div>
      </dl>
      <h3>Activity</h3>
      <ApprovalTimeline steps={s.activity} showVersions={s.revision > 1} />
    </section>
  );
}

function EntryLinesTable({ lines }: { lines: LedgerEntryDetail["lines"] }) {
  return (
    <div className={styles.tableWrap}>
      <table className={styles.table}>
        <thead>
          <tr>
            <th scope="col">Line</th>
            <th scope="col">Account</th>
            <th scope="col">Debit</th>
            <th scope="col">Credit</th>
          </tr>
        </thead>
        <tbody>
          {lines.map((line) => (
            <tr key={line.lineNumber}>
              <td data-label="Line">{line.lineNumber}</td>
              <td data-label="Account">
                {line.accountName ?? "Account"}
                {line.accountCode ? <small className={styles.accountCode}> {line.accountCode}</small> : null}
              </td>
              <td data-label="Debit">
                <MoneyText paise={line.debitPaise} />
              </td>
              <td data-label="Credit">
                <MoneyText paise={line.creditPaise} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
