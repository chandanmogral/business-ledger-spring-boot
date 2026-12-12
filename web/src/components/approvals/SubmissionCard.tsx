"use client";

import Link from "next/link";
import { useId, useState } from "react";
import type { ScopeSelection } from "@/lib/access-context-shared";
import {
  approvalFailureText,
  decideSubmission,
  resubmitSubmission,
  type SubmissionAction,
} from "@/lib/client/approvals-client";
import {
  ACTIVITY_LABELS,
  describeRule,
  latestChangeRequest,
  progressSummary,
  STATUS_LABELS,
  type Submission,
} from "@/lib/approvals/types";
import { formatDateOnly } from "@/lib/dates";
import { eventChoiceLabel } from "@/lib/financial/event-types";
import { rupeesToPaise } from "@/lib/financial/rupees-to-paise";
import { paiseToBigInt } from "@/lib/money";
import { MoneyText } from "@/components/financial/MoneyText";
import styles from "./Approvals.module.css";

function formatWhen(iso: string | null): string {
  if (!iso) return "";
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleString("en-IN", { day: "numeric", month: "short", year: "numeric", hour: "numeric", minute: "2-digit" });
}

function statusClass(status: Submission["status"]): string {
  if (status === "PENDING") return styles.statusPending;
  if (status === "CHANGES_REQUESTED") return styles.statusChanges;
  if (status === "APPROVED") return styles.statusApproved;
  if (status === "REJECTED") return styles.statusRejected;
  return styles.status;
}

/** "1500.5" style text for an amount field, from paise. */
function paiseToRupeeInput(value: Submission["amountPaise"]): string {
  const paise = paiseToBigInt(value);
  const whole = paise / BigInt(100);
  const fraction = paise % BigInt(100);
  return fraction === BigInt(0) ? whole.toString() : `${whole}.${fraction.toString().padStart(2, "0")}`;
}

type Mode = "idle" | "reject" | "comment" | "review" | "edit" | "withdraw";

type Props = {
  submission: Submission;
  scope: ScopeSelection;
  onChanged: (updated: Submission) => void;
  defaultOpen?: boolean;
  /** Open straight into the edit-and-resend form (for an entry sent back to its submitter). */
  startEditing?: boolean;
};

/** One held (or decided) entry, with the actions the server says this viewer may take. */
export function SubmissionCard({ submission, scope, onChanged, defaultOpen = false, startEditing = false }: Props) {
  const [open, setOpen] = useState(defaultOpen);
  const [mode, setMode] = useState<Mode>(startEditing && submission.viewer.canResubmit ? "edit" : "idle");
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ kind: "error" | "success"; text: string } | null>(null);
  const [draft, setDraft] = useState(() => ({
    amount: paiseToRupeeInput(submission.amountPaise),
    entryDate: submission.entryDate,
    description: submission.description,
    reference: submission.reference ?? "",
  }));
  const noteId = useId();
  const detailsId = useId();
  const formId = useId();
  const s = submission;
  const v = s.viewer;
  const pending = s.status === "PENDING";
  const actionable = pending && (v.canApprove || v.canReject || v.canReview);
  const namedCount = s.policy.approverSource === "CUSTOM" ? s.progress.businessApprovers.length : 0;
  const sentBack = latestChangeRequest(s);

  function enter(next: Mode) {
    setMessage(null);
    setNote("");
    if (next === "edit") {
      setDraft({
        amount: paiseToRupeeInput(s.amountPaise),
        entryDate: s.entryDate,
        description: s.description,
        reference: s.reference ?? "",
      });
    }
    setMode(next);
  }

  async function act(action: SubmissionAction) {
    if ((action === "reject" || action === "request-changes") && !note.trim()) {
      setMessage({
        kind: "error",
        text:
          action === "reject"
            ? "Give a reason so the person who submitted it knows why."
            : "Write what needs to change so the person who submitted it can fix it.",
      });
      return;
    }
    setBusy(true);
    setMessage(null);
    const result = await decideSubmission(s.id, action, scope, note);
    setBusy(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: approvalFailureText(result, "That did not work. Try again.") });
      return;
    }
    setMode("idle");
    setNote("");
    const updated = result.data;
    const done: Record<SubmissionAction, string> = {
      withdraw: "Withdrawn. It will not be posted.",
      reject: "Rejected. The person who submitted it can see your reason.",
      "request-changes": "Sent back. The person who submitted it will edit it and send it again.",
      review: updated.viewer.soleApprover
        ? "Marked reviewed. You are the only approver, so it still needs your approval or rejection."
        : "Marked reviewed. The other approvers can see this.",
      approve:
        updated.status === "APPROVED"
          ? "Approved and posted to the ledger."
          : "Your approval is recorded. It still needs the approvals shown below.",
    };
    setMessage({ kind: "success", text: done[action] });
    onChanged(updated);
  }

  async function resend() {
    const amount = rupeesToPaise(draft.amount);
    if (!amount.ok || amount.paise.startsWith("-") || /^0+$/.test(amount.paise)) {
      setMessage({ kind: "error", text: amount.ok ? "Amount must be more than zero." : amount.error });
      return;
    }
    if (!draft.description.trim()) {
      setMessage({ kind: "error", text: "Description is required." });
      return;
    }
    if (!/^\d{4}-\d{2}-\d{2}$/.test(draft.entryDate)) {
      setMessage({ kind: "error", text: "Choose the entry date." });
      return;
    }
    setBusy(true);
    setMessage(null);
    const result = await resubmitSubmission(
      s.id,
      {
        revision: s.revision,
        amountPaise: amount.paise,
        entryDate: draft.entryDate,
        description: draft.description.trim(),
        reference: draft.reference.trim() || null,
        note: note.trim() || null,
      },
      scope,
    );
    setBusy(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: approvalFailureText(result, "It was not sent. Try again.") });
      return;
    }
    setMode("idle");
    setNote("");
    setMessage({ kind: "success", text: "Sent again. It goes through the approval rule from the start." });
    onChanged(result.data);
  }

  return (
    <li className={`${styles.card} ${actionable ? styles.cardActionable : ""}`}>
      <div className={styles.cardTop}>
        <h3 className={styles.title}>
          {eventChoiceLabel(s.entryEvent)} · <span className={styles.amount}><MoneyText paise={s.amountPaise} /></span>
        </h3>
        <span className={statusClass(s.status)}>{STATUS_LABELS[s.status]}</span>
      </div>
      <p className={styles.meta}>
        {s.businessName} · {s.ledgerName} · dated {formatDateOnly(s.entryDate)}
        {s.revision > 1 ? <> · version {s.revision}</> : null}
      </p>
      <p className={styles.note}>
        {s.description}
        {s.reference ? <span className={styles.meta}> · Ref {s.reference}</span> : null}
      </p>
      <p className={styles.meta}>
        Submitted by {s.submittedByDisplayName ?? "a team member"} · {formatWhen(s.submittedAt)}
      </p>

      {sentBack ? (
        <div className={styles.infoBox} role="note">
          <strong>Sent back by {sentBack.displayName ?? "an approver"}:</strong> “{sentBack.note}”
          <br />
          <span className={styles.meta}>
            {v.canResubmit
              ? "Edit the entry and send it again, or withdraw it."
              : "Waiting for the person who submitted it to edit and send it again."}
          </span>
        </div>
      ) : null}

      {pending ? (
        <p className={styles.progress}>
          <strong>Needs:</strong> {describeRule(s.policy, namedCount)}
          <span aria-hidden="true">·</span>
          {progressSummary(s)}
        </p>
      ) : s.status !== "CHANGES_REQUESTED" ? (
        <p className={styles.meta}>
          {STATUS_LABELS[s.status]} by {s.decidedByDisplayName ?? "—"} · {formatWhen(s.decidedAt)}
          {s.decisionNote ? <> · “{s.decisionNote}”</> : null}
        </p>
      ) : null}

      {pending && s.reviews.length > 0 ? (
        <p className={styles.reviewed}>
          <span aria-hidden="true">✓</span> Reviewed by{" "}
          {s.reviews.map((review, index) => (
            <span key={review.userId}>
              {index > 0 ? ", " : ""}
              <strong>{review.displayName ?? "Team member"}</strong>
              {review.note ? <> (“{review.note}”)</> : null}
            </span>
          ))}
          <span className={styles.meta}> · a review does not approve</span>
        </p>
      ) : null}

      {message ? (
        <p className={message.kind === "error" ? styles.errorBox : styles.successBox} role={message.kind === "error" ? "alert" : "status"}>
          {message.text}
        </p>
      ) : null}

      {mode === "withdraw" ? (
        <p className={styles.warnBox} role="alert">
          <strong>Withdraw this entry?</strong> It will not be posted and the approvers will no longer see it as
          waiting. This cannot be undone; to post it later, add it again as a new entry.
        </p>
      ) : null}

      {mode === "reject" || mode === "comment" || mode === "review" ? (
        <div className={styles.field}>
          {mode === "review" && v.soleApprover ? (
            <p className={styles.warnBox} role="note">
              You are the only approver for this entry. Marking it reviewed will not approve it: kindly continue to
              approve or reject it.
            </p>
          ) : null}
          <label htmlFor={noteId}>
            {mode === "reject"
              ? "Reason for rejecting (the submitter sees this)"
              : mode === "comment"
                ? "What needs to change (the submitter sees this and edits the entry)"
                : "Review note for the other approvers (optional)"}
          </label>
          <textarea
            id={noteId}
            className={styles.noteInput}
            value={note}
            maxLength={500}
            onChange={(event) => setNote(event.target.value)}
            disabled={busy}
          />
        </div>
      ) : null}

      {mode === "edit" ? (
        <fieldset className={styles.editForm} aria-describedby={`${formId}-hint`}>
          <legend>Edit and send again</legend>
          <p id={`${formId}-hint`} className={styles.meta}>
            It goes back through the approval rule from the start. Earlier approvals and reviews no longer count.
          </p>
          <div className={styles.editGrid}>
            <label className={styles.field}>
              Amount (₹)
              <input
                inputMode="decimal"
                value={draft.amount}
                onChange={(event) => setDraft({ ...draft, amount: event.target.value })}
                disabled={busy}
              />
            </label>
            <label className={styles.field}>
              Entry date
              <input
                type="date"
                value={draft.entryDate}
                onChange={(event) => setDraft({ ...draft, entryDate: event.target.value })}
                disabled={busy}
              />
            </label>
            <label className={`${styles.field} ${styles.editWide}`}>
              Description
              <input
                value={draft.description}
                maxLength={500}
                onChange={(event) => setDraft({ ...draft, description: event.target.value })}
                disabled={busy}
              />
            </label>
            <label className={styles.field}>
              Reference (optional)
              <input
                value={draft.reference}
                maxLength={200}
                onChange={(event) => setDraft({ ...draft, reference: event.target.value })}
                disabled={busy}
              />
            </label>
            <label className={`${styles.field} ${styles.editWide}`}>
              Message to approvers (optional)
              <textarea
                className={styles.noteInput}
                value={note}
                maxLength={500}
                onChange={(event) => setNote(event.target.value)}
                disabled={busy}
              />
            </label>
          </div>
        </fieldset>
      ) : null}

      <div className={styles.actions}>
        {mode === "idle" ? (
          <>
            {pending && v.canApprove ? (
              <button type="button" className={styles.primaryButton} disabled={busy} onClick={() => void act("approve")}>
                {busy ? "Working…" : "Approve"}
              </button>
            ) : null}
            {pending && v.canReview ? (
              <button type="button" className={styles.secondaryButton} disabled={busy} onClick={() => enter("review")}>
                Review
              </button>
            ) : null}
            {pending && v.canRequestChanges ? (
              <button type="button" className={styles.secondaryButton} disabled={busy} onClick={() => enter("comment")}>
                Comment
              </button>
            ) : null}
            {v.canReject ? (
              <button type="button" className={styles.dangerButton} disabled={busy} onClick={() => enter("reject")}>
                Reject
              </button>
            ) : null}
            {v.canResubmit ? (
              <button type="button" className={styles.primaryButton} disabled={busy} onClick={() => enter("edit")}>
                Edit and send again
              </button>
            ) : null}
            {v.canWithdraw ? (
              <button type="button" className={styles.secondaryButton} disabled={busy} onClick={() => enter("withdraw")}>
                Withdraw
              </button>
            ) : null}
            {pending && v.reviewedByMe ? <span className={styles.meta}>You reviewed this.</span> : null}
            {pending && !actionable && !v.canWithdraw ? (
              <span className={styles.meta}>
                {v.myDecision === "APPROVED" ? "You approved this. Waiting for the others." : "Waiting for other approvers."}
              </span>
            ) : null}
          </>
        ) : (
          <>
            {mode === "withdraw" ? (
              <button type="button" className={styles.dangerButton} disabled={busy} onClick={() => void act("withdraw")}>
                {busy ? "Withdrawing…" : "Yes, withdraw"}
              </button>
            ) : mode === "reject" ? (
              <button type="button" className={styles.dangerButton} disabled={busy} onClick={() => void act("reject")}>
                {busy ? "Working…" : "Confirm reject"}
              </button>
            ) : mode === "comment" ? (
              <button type="button" className={styles.primaryButton} disabled={busy} onClick={() => void act("request-changes")}>
                {busy ? "Working…" : "Send back for changes"}
              </button>
            ) : mode === "review" ? (
              <button type="button" className={styles.primaryButton} disabled={busy} onClick={() => void act("review")}>
                {busy ? "Working…" : "Mark reviewed"}
              </button>
            ) : (
              <button type="button" className={styles.primaryButton} disabled={busy} onClick={() => void resend()}>
                {busy ? "Sending…" : "Send again"}
              </button>
            )}
            <button type="button" className={styles.secondaryButton} disabled={busy} onClick={() => setMode("idle")}>
              {mode === "withdraw" ? "Keep it" : "Cancel"}
            </button>
          </>
        )}
        {s.journalEntryId ? (
          <Link className={styles.linkButton} href={`/ledgers/${s.ledgerId}/entries/${s.journalEntryId}`}>
            View posted entry
          </Link>
        ) : null}
        <button
          type="button"
          className={styles.linkButton}
          aria-expanded={open}
          aria-controls={detailsId}
          onClick={() => setOpen((value) => !value)}
        >
          {open ? "Hide details" : "Details"}
        </button>
      </div>

      {open ? (
        <div id={detailsId} className={styles.details}>
          <dl className={styles.detailsGrid}>
            <div>
              <dt>Rule{s.revision > 1 ? " (set when last sent)" : " (fixed when submitted)"}</dt>
              <dd>{describeRule(s.policy, namedCount)}</dd>
            </div>
            <div>
              <dt>Organization admin approval</dt>
              <dd>
                {s.policy.orgAdminRequired ? "Required" : "Not required"}
                {s.policy.orgAdminOverride ? "; one org admin approval completes it" : ""}
              </dd>
            </div>
            <div>
              <dt>Submitted</dt>
              <dd>{formatWhen(s.submittedAt)}</dd>
            </div>
          </dl>
          {s.progress.businessApprovers.length > 0 ? (
            <div>
              <p className={styles.meta}>Business-level approvers</p>
              <ul className={styles.chips}>
                {s.progress.businessApprovers.map((approver) => (
                  <li
                    key={approver.userId}
                    className={
                      approver.decision === "APPROVED"
                        ? styles.chipApproved
                        : approver.decision === "REJECTED"
                          ? styles.chipRejected
                          : styles.chip
                    }
                  >
                    <span aria-hidden="true">{approver.decision === "APPROVED" ? "✓" : approver.decision === "REJECTED" ? "✕" : "•"}</span>
                    {approver.displayName ?? "Team member"}
                    <span className="bl-sr-only">
                      {approver.decision === "APPROVED" ? " approved" : approver.decision === "REJECTED" ? " rejected" : " has not decided"}
                    </span>
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
          <div>
            <p className={styles.meta}>Activity</p>
            <ol className={styles.trail}>
              {s.activity.map((step, index) => (
                <li key={`${step.kind}-${step.userId}-${step.at}-${index}`}>
                  <span>
                    <strong>{step.displayName ?? "Team member"}</strong> {ACTIVITY_LABELS[step.kind]}
                    {s.revision > 1 ? <span className={styles.meta}> · version {step.revision}</span> : null}
                  </span>
                  <span className={styles.meta}>{formatWhen(step.at)}</span>
                  {step.changeSummary ? <span>Changed: {step.changeSummary}</span> : null}
                  {step.note ? <span>“{step.note}”</span> : null}
                </li>
              ))}
            </ol>
          </div>
        </div>
      ) : null}
    </li>
  );
}
