/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { Fragment, useCallback, useEffect, useState } from "react";
import type { ScopeSelection } from "@/lib/access-context-shared";
import { approvalFailureText, decideSubmission, getApprovals } from "@/lib/client/approvals-client";
import {
  STATUS_LABELS,
  latestChangeRequest,
  progressSummary,
  type Submission,
  type SubmissionList,
} from "@/lib/approvals/types";
import { SubmissionCard } from "@/components/approvals/SubmissionCard";
import cardStyles from "@/components/approvals/Approvals.module.css";
import { formatDateOnly } from "@/lib/dates";
import { eventChoiceLabel } from "@/lib/financial/event-types";
import { MoneyText } from "./MoneyText";
import styles from "./LedgerWorkspace.module.css";

type Props = { ledgerId: string; scope: ScopeSelection };

/**
 * Entries on this ledger that are waiting for approval or were sent back for changes, or were rejected or withdrawn in the last 30 days. They are
 * not in the balance or the transactions below. Submitters see their own; approvers of the business see everyone's.
 */
export function PendingSubmissionsTable({ ledgerId, scope }: Props) {
  const [rows, setRows] = useState<Submission[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  // The row opened below the table: its details and activity, or the edit-and-resend form.
  const [expanded, setExpanded] = useState<{ id: string; edit: boolean } | null>(null);
  const [confirmWithdrawId, setConfirmWithdrawId] = useState<string | null>(null);

  function toggle(id: string, edit: boolean) {
    setExpanded((current) => (current?.id === id && current.edit === edit ? null : { id, edit }));
  }

  const load = useCallback(async () => {
    const result = await getApprovals<SubmissionList>(`/api/bff/financial/ledgers/${ledgerId}/submissions`, scope);
    if (result.ok) {
      setRows(result.data.submissions);
      setError(null);
    } else if (result.status !== 403) {
      setError(approvalFailureText(result, "Entries waiting for approval could not be loaded."));
    }
  }, [ledgerId, scope]);

  useEffect(() => {
    setRows([]);
    void load();
  }, [load]);

  async function withdraw(submission: Submission) {
    setBusyId(submission.id);
    const result = await decideSubmission(submission.id, "withdraw", scope);
    setBusyId(null);
    setConfirmWithdrawId(null);
    if (!result.ok) {
      setError(approvalFailureText(result, "It could not be withdrawn. Try again."));
      return;
    }
    setRows((current) => current.map((row) => (row.id === submission.id ? result.data : row)));
  }

  if (rows.length === 0 && !error) {
    return null;
  }
  const waiting = rows.filter((row) => row.status === "PENDING" || row.status === "CHANGES_REQUESTED").length;

  return (
    <section aria-labelledby={`pending-${ledgerId}`}>
      <h2 id={`pending-${ledgerId}`} className={styles.sectionTitle}>
        Waiting for approval{waiting > 0 ? ` (${waiting})` : ""}
      </h2>
      <p className={styles.subheading}>Not in the balance or transactions until approved.</p>
      {error ? (
        <div className={styles.errorBox} role="alert">
          <p>{error}</p>
        </div>
      ) : null}
      {rows.length > 0 ? (
        <div className={styles.tableWrap}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th scope="col">Date</th>
                <th scope="col">Activity</th>
                <th scope="col">Note</th>
                <th scope="col">Amount</th>
                <th scope="col">Status</th>
                <th scope="col">
                  <span className="bl-sr-only">Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {rows.map((row) => {
                const sentBack = latestChangeRequest(row);
                return (
                <Fragment key={row.id}>
                <tr>
                  <td data-label="Date">{formatDateOnly(row.entryDate)}</td>
                  <td data-label="Activity">{eventChoiceLabel(row.entryEvent)}</td>
                  <td data-label="Note">
                    {row.description}
                    <br />
                    <small>by {row.submittedByDisplayName ?? "a team member"}</small>
                  </td>
                  <td data-label="Amount" className={styles.amount}>
                    <MoneyText paise={row.amountPaise} />
                  </td>
                  <td data-label="Status">
                    {STATUS_LABELS[row.status]}
                    {row.status === "PENDING" ? (
                      <>
                        <br />
                        <small>{progressSummary(row)}</small>
                      </>
                    ) : sentBack ? (
                      <>
                        <br />
                        <small>
                          {sentBack.displayName ?? "An approver"}: “{sentBack.note}”
                        </small>
                      </>
                    ) : row.decisionNote ? (
                      <>
                        <br />
                        <small>“{row.decisionNote}”</small>
                      </>
                    ) : null}
                  </td>
                  <td data-label="Actions">
                    {confirmWithdrawId === row.id ? (
                      <div className={styles.rowActions} role="group" aria-label="Confirm withdraw">
                        <small>Withdraw it? It will not be posted.</small>
                        <button
                          type="button"
                          className={cardStyles.dangerButton}
                          disabled={busyId === row.id}
                          onClick={() => void withdraw(row)}
                        >
                          {busyId === row.id ? "Withdrawing…" : "Yes, withdraw"}
                        </button>
                        <button
                          type="button"
                          className={styles.secondaryButton}
                          disabled={busyId === row.id}
                          onClick={() => setConfirmWithdrawId(null)}
                        >
                          Keep it
                        </button>
                      </div>
                    ) : (
                      <div className={styles.rowActions}>
                        {row.viewer.canResubmit ? (
                          <button
                            type="button"
                            className={styles.secondaryButton}
                            aria-expanded={expanded?.id === row.id && expanded.edit}
                            onClick={() => toggle(row.id, true)}
                          >
                            {expanded?.id === row.id && expanded.edit ? "Close" : "Edit and send again"}
                          </button>
                        ) : null}
                        {row.viewer.canWithdraw ? (
                          <button
                            type="button"
                            className={styles.secondaryButton}
                            onClick={() => setConfirmWithdrawId(row.id)}
                          >
                            Withdraw
                          </button>
                        ) : null}
                        {row.status === "PENDING" &&
                        (row.viewer.canApprove || row.viewer.canReject || row.viewer.canReview) ? (
                          <Link className={styles.linkButton} href="/approvals">
                            Review
                          </Link>
                        ) : null}
                        <button
                          type="button"
                          className={styles.linkButton}
                          aria-expanded={expanded?.id === row.id && !expanded.edit}
                          onClick={() => toggle(row.id, false)}
                        >
                          {expanded?.id === row.id && !expanded.edit ? "Hide activity" : "Activity"}
                        </button>
                      </div>
                    )}
                  </td>
                </tr>
                {expanded?.id === row.id ? (
                  <tr>
                    <td colSpan={6}>
                      <ul className={cardStyles.list}>
                        <SubmissionCard
                          key={`${row.id}-${expanded.edit ? "edit" : "view"}`}
                          submission={row}
                          scope={scope}
                          startEditing={expanded.edit}
                          defaultOpen={!expanded.edit}
                          onChanged={(updated) => {
                            setRows((current) => current.map((item) => (item.id === updated.id ? updated : item)));
                            if (expanded.edit && updated.status !== "CHANGES_REQUESTED") {
                              setExpanded({ id: updated.id, edit: false });
                            }
                          }}
                        />
                      </ul>
                    </td>
                  </tr>
                ) : null}
                </Fragment>
                );
              })}
            </tbody>
          </table>
        </div>
      ) : null}
    </section>
  );
}
