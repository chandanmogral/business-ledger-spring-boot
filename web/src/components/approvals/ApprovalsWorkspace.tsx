/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { EmptyState } from "@/components/ui/EmptyState";
import { approvalFailureText, getApprovals } from "@/lib/client/approvals-client";
import type { Submission, SubmissionList } from "@/lib/approvals/types";
import { validateDateRange } from "@/lib/dates";
import { SubmissionCard } from "./SubmissionCard";
import styles from "./Approvals.module.css";

type Tab = "pending" | "history";
const PAGE_SIZE = 25;

/**
 * Approvals: entries held for approval (ADR-0004) and the decisions already made. The server decides what each person
 * sees: organization admins everything, business admins their own businesses, named approvers what they are named on.
 */
export function ApprovalsWorkspace() {
  const { organizationId, businessIds, scopeStatus, accessContext } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const searchParams = useSearchParams();
  const router = useRouter();
  const tab: Tab = searchParams.get("tab") === "history" ? "history" : "pending";

  const organization = accessContext.organizations.find((org) => org.organizationId === organizationId) ?? null;
  const isOrgAdmin = organization?.orgRole === "ORG_ADMIN";
  const businesses = organization?.businesses ?? [];

  const [pending, setPending] = useState<Submission[] | null>(null);
  const [pendingError, setPendingError] = useState<string | null>(null);
  const [mineOnly, setMineOnly] = useState(true);

  const [history, setHistory] = useState<Submission[] | null>(null);
  const [historyError, setHistoryError] = useState<string | null>(null);
  const [filters, setFilters] = useState({ status: "", businessId: "", fromDate: "", toDate: "" });
  const [page, setPage] = useState(0);

  const loadPending = useCallback(async () => {
    setPendingError(null);
    const result = await getApprovals<SubmissionList>("/api/bff/approvals/pending", scope);
    if (result.ok) {
      setPending(result.data.submissions);
    } else {
      setPending([]);
      setPendingError(approvalFailureText(result, "Waiting entries could not be loaded."));
    }
  }, [scope]);

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId) {
      return;
    }
    setPending(null);
    void loadPending();
  }, [scopeStatus, organizationId, loadPending]);

  useEffect(() => {
    if (tab !== "history" || scopeStatus !== "ok" || !organizationId) {
      return;
    }
    const rangeError = filters.fromDate && filters.toDate ? validateDateRange(filters.fromDate, filters.toDate) : null;
    if (rangeError) {
      setHistoryError(rangeError);
      return;
    }
    let cancelled = false;
    setHistory(null);
    setHistoryError(null);
    const params = new URLSearchParams({ page: String(page), size: String(PAGE_SIZE) });
    for (const [key, value] of Object.entries(filters)) {
      if (value) params.set(key, value);
    }
    void getApprovals<SubmissionList>(`/api/bff/approvals/history?${params.toString()}`, scope).then((result) => {
      if (cancelled) return;
      if (result.ok) {
        setHistory(result.data.submissions);
      } else {
        setHistory([]);
        setHistoryError(approvalFailureText(result, "Approval history could not be loaded."));
      }
    });
    return () => {
      cancelled = true;
    };
  }, [tab, scopeStatus, organizationId, scope, filters, page]);

  function selectTab(next: Tab) {
    const params = new URLSearchParams(searchParams.toString());
    if (next === "history") params.set("tab", "history");
    else params.delete("tab");
    router.replace(`/approvals?${params.toString()}`);
  }

  function replaceSubmission(updated: Submission) {
    setPending((rows) => rows?.map((row) => (row.id === updated.id ? updated : row)) ?? rows);
  }

  if (scopeStatus === "forbidden") {
    return <EmptyState title="No access" description="Approvals are outside your selected businesses." />;
  }

  const actionable = (pending ?? []).filter((row) => row.status === "PENDING" && (row.viewer.canApprove || row.viewer.canReject || row.viewer.canReview));
  const visiblePending = (pending ?? []).filter((row) => !mineOnly || row.viewer.canApprove || row.viewer.canReject || row.viewer.canReview || row.viewer.canResubmit);

  return (
    <div className={styles.page}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.heading}>Approvals</h1>
          <p className={styles.subheading}>
            {isOrgAdmin
              ? "Entries from ledger loggers wait here until the approval rule for their business is met. You see every business."
              : "Entries from ledger loggers in the businesses you approve for wait here until the approval rule is met."}
          </p>
        </div>
        <div className={styles.tabs} role="tablist" aria-label="Approvals views">
          <button
            type="button"
            role="tab"
            aria-selected={tab === "pending"}
            className={tab === "pending" ? styles.tabActive : styles.tab}
            onClick={() => selectTab("pending")}
          >
            Waiting
            {actionable.length > 0 ? <span className={styles.count}>{actionable.length}</span> : null}
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === "history"}
            className={tab === "history" ? styles.tabActive : styles.tab}
            onClick={() => selectTab("history")}
          >
            History
          </button>
        </div>
      </header>

      {tab === "pending" ? (
        <section aria-label="Entries waiting for approval" className={styles.page}>
          <div className={styles.toolbar}>
            <label className={styles.checkbox}>
              <input type="checkbox" checked={mineOnly} onChange={(event) => setMineOnly(event.target.checked)} />
              Only entries I can act on
            </label>
            <button type="button" className={styles.secondaryButton} onClick={() => void loadPending()}>
              Refresh
            </button>
          </div>
          {pendingError ? <p className={styles.errorBox} role="alert">{pendingError}</p> : null}
          {pending === null ? <div className={styles.skeleton} aria-busy="true" aria-label="Loading waiting entries" /> : null}
          {pending !== null && visiblePending.length === 0 && !pendingError ? (
            <EmptyState
              title={mineOnly ? "Nothing needs your approval" : "Nothing is waiting"}
              description={
                mineOnly && (pending?.length ?? 0) > 0
                  ? "Some entries are waiting for other approvers. Clear the filter to see them."
                  : "When a ledger logger posts an entry that needs approval, it appears here."
              }
            />
          ) : null}
          {visiblePending.length > 0 ? (
            <ul className={styles.list}>
              {visiblePending.map((submission) => (
                <SubmissionCard key={submission.id} submission={submission} scope={scope} onChanged={replaceSubmission} />
              ))}
            </ul>
          ) : null}
        </section>
      ) : (
        <section aria-label="Approval history" className={styles.page}>
          <form className={styles.toolbar} onSubmit={(event) => event.preventDefault()}>
            <div className={styles.field}>
              <label htmlFor="approval-status">Outcome</label>
              <select
                id="approval-status"
                value={filters.status}
                onChange={(event) => {
                  setPage(0);
                  setFilters({ ...filters, status: event.target.value });
                }}
              >
                <option value="">All outcomes</option>
                <option value="APPROVED">Approved</option>
                <option value="REJECTED">Rejected</option>
                <option value="WITHDRAWN">Withdrawn</option>
              </select>
            </div>
            {businesses.length > 1 ? (
              <div className={styles.field}>
                <label htmlFor="approval-business">Business</label>
                <select
                  id="approval-business"
                  value={filters.businessId}
                  onChange={(event) => {
                    setPage(0);
                    setFilters({ ...filters, businessId: event.target.value });
                  }}
                >
                  <option value="">All businesses</option>
                  {businesses.map((business) => (
                    <option key={business.businessId} value={business.businessId}>
                      {business.name}
                    </option>
                  ))}
                </select>
              </div>
            ) : null}
            <div className={styles.field}>
              <label htmlFor="approval-from">Decided from</label>
              <input
                id="approval-from"
                type="date"
                value={filters.fromDate}
                onChange={(event) => {
                  setPage(0);
                  setFilters({ ...filters, fromDate: event.target.value });
                }}
              />
            </div>
            <div className={styles.field}>
              <label htmlFor="approval-to">To</label>
              <input
                id="approval-to"
                type="date"
                value={filters.toDate}
                onChange={(event) => {
                  setPage(0);
                  setFilters({ ...filters, toDate: event.target.value });
                }}
              />
            </div>
          </form>
          {historyError ? <p className={styles.errorBox} role="alert">{historyError}</p> : null}
          {history === null && !historyError ? <div className={styles.skeleton} aria-busy="true" aria-label="Loading approval history" /> : null}
          {history !== null && history.length === 0 && !historyError ? (
            <EmptyState title="No decisions yet" description="Approved, rejected and withdrawn entries appear here." />
          ) : null}
          {history && history.length > 0 ? (
            <>
              <ul className={styles.list}>
                {history.map((submission) => (
                  <SubmissionCard
                    key={submission.id}
                    submission={submission}
                    scope={scope}
                    onChanged={(updated) => setHistory((rows) => rows?.map((row) => (row.id === updated.id ? updated : row)) ?? rows)}
                  />
                ))}
              </ul>
              <div className={styles.pagination}>
                <button type="button" className={styles.secondaryButton} disabled={page === 0} onClick={() => setPage(page - 1)}>
                  Previous
                </button>
                <span>{page + 1}</span>
                <button
                  type="button"
                  className={styles.secondaryButton}
                  disabled={history.length < PAGE_SIZE}
                  onClick={() => setPage(page + 1)}
                >
                  Next
                </button>
              </div>
            </>
          ) : null}
        </section>
      )}
    </div>
  );
}
