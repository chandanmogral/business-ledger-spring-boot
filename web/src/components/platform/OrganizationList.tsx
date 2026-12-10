"use client";

import Link from "next/link";
import { FormEvent, useEffect, useRef, useState } from "react";
import { formatDateOnly } from "@/lib/dates";
import {
  describePlatformError,
  formatMinor,
  type OrganizationStatus,
  type PlatformOrganization,
} from "@/lib/platform-organizations";
import { platformWrite } from "./platform-fetch";
import styles from "./platform.module.css";

export const STATUS_TEXT: Record<OrganizationStatus, { label: string; detail: string; glyph: string }> = {
  ACTIVE: { label: "Active", detail: "Members can sign in", glyph: "●" },
  SUSPENDED: { label: "Suspended", detail: "Reversible — can be reactivated", glyph: "❚❚" },
  PERMANENTLY_BLOCKED: { label: "Permanently blocked", detail: "Irreversible — no changes allowed", glyph: "⛔" },
};

function date(value: string | null | undefined): string {
  return value ? formatDateOnly(value) : "—";
}

type Props = {
  rows: PlatformOrganization[];
  loading: boolean;
  loadError: string | null;
  onChanged: () => Promise<void>;
};

export function OrganizationList({ rows, loading, loadError, onChanged }: Props) {
  const [busyId, setBusyId] = useState<string | null>(null);
  const [notice, setNotice] = useState<{ kind: "status" | "alert"; text: string } | null>(null);
  const [blocking, setBlocking] = useState<PlatformOrganization | null>(null);
  const [filter, setFilter] = useState("");

  async function toggleSuspension(row: PlatformOrganization) {
    if (busyId) {
      return;
    }
    const target = row.status === "ACTIVE" ? "SUSPENDED" : "ACTIVE";
    setBusyId(row.id);
    setNotice(null);
    const result = await platformWrite<PlatformOrganization>(
      `/api/bff/platform/organizations/${row.id}`,
      "PATCH",
      { status: target },
    );
    setBusyId(null);
    if (result.ok) {
      setNotice({ kind: "status", text: `${row.name} is now ${target === "ACTIVE" ? "active" : "suspended"}.` });
    } else {
      setNotice({
        kind: "alert",
        text: describePlatformError(result.code, `${row.name} was not updated. Try again.`),
      });
    }
    await onChanged();
  }

  const query = filter.trim().toLowerCase();
  const visible = query
    ? rows.filter((row) => row.name.toLowerCase().includes(query) || row.slug.includes(query))
    : rows;
  const counts = rows.reduce(
    (acc, row) => ({ ...acc, [row.status]: (acc[row.status] ?? 0) + 1 }),
    {} as Partial<Record<OrganizationStatus, number>>,
  );

  return (
    <section className={styles.card} aria-labelledby="organizations-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="organizations-heading">Organizations</h2>
          <p>
            {rows.length} total · {counts.ACTIVE ?? 0} active · {counts.SUSPENDED ?? 0} suspended ·{" "}
            {counts.PERMANENTLY_BLOCKED ?? 0} permanently blocked
          </p>
        </div>
        <label className={styles.search}>
          <span className={styles.visuallyHidden}>Filter organizations</span>
          <input
            type="search"
            placeholder="Filter by name or slug"
            value={filter}
            onChange={(event) => setFilter(event.target.value)}
          />
        </label>
      </header>

      {notice ? (
        <p className={notice.kind === "status" ? styles.successBanner : styles.errorBanner} role={notice.kind}>
          {notice.text}
        </p>
      ) : null}
      {loadError ? <p className={styles.errorBanner} role="alert">{loadError}</p> : null}
      {loading && rows.length === 0 ? <p className={styles.muted}>Loading organizations…</p> : null}
      {!loading && !loadError && rows.length === 0 ? (
        <div className={styles.emptyState}>
          <strong>No organizations yet</strong>
          <span>Use <strong>Add Organization</strong> to register the first customer.</span>
        </div>
      ) : null}

      <ul className={styles.orgList}>
        {visible.map((row) => {
          const status = STATUS_TEXT[row.status];
          const billing = row.billing;
          const blocked = row.status === "PERMANENTLY_BLOCKED";
          return (
            <li key={row.id} className={blocked ? `${styles.orgRow} ${styles.orgRowBlocked}` : styles.orgRow}>
              <div className={styles.orgIdentity}>
                <strong>{row.name}</strong>
                <span className={styles.slug}>{row.slug}</span>
                <span className={`${styles.badge} ${styles[`badge_${row.status}`]}`}>
                  <span aria-hidden="true">{status.glyph}</span> {status.label}
                </span>
                <span className={styles.badgeDetail}>{status.detail}</span>
              </div>
              <dl className={styles.billingSummary}>
                <div>
                  <dt>Billing</dt>
                  <dd>{formatMinor(billing?.billingAmountMinor, billing?.currency)}</dd>
                </div>
                <div>
                  <dt>Pending</dt>
                  <dd className={billing?.pendingAmountMinor ? styles.pending : undefined}>
                    {formatMinor(billing?.pendingAmountMinor, billing?.currency)}
                  </dd>
                </div>
                <div>
                  <dt>Bill date</dt>
                  <dd>{date(billing?.billDate)}</dd>
                </div>
                <div>
                  <dt>Paid through</dt>
                  <dd>{date(billing?.paidThroughDate)}</dd>
                </div>
                <div>
                  <dt>Manager</dt>
                  <dd>{billing?.managerName ?? "—"}</dd>
                </div>
              </dl>
              <div className={styles.orgActions}>
                <Link
                  href={`/platform/${row.id}`}
                  className={styles.secondaryButton}
                  aria-label={`${blocked ? "View" : "Edit"} ${row.name}`}
                >
                  {blocked ? "View" : "Edit"}
                </Link>
                {blocked ? (
                  <p className={styles.blockedNote}>
                    Blocked {row.permanentlyBlockedAt ? date(row.permanentlyBlockedAt.slice(0, 10)) : ""}
                    {row.permanentBlockReason ? <> · {row.permanentBlockReason}</> : null}
                  </p>
                ) : (
                  <>
                    <button
                      type="button"
                      className={styles.secondaryButton}
                      onClick={() => void toggleSuspension(row)}
                      disabled={busyId !== null}
                      aria-label={`${row.status === "ACTIVE" ? "Suspend" : "Reactivate"} ${row.name}`}
                    >
                      {busyId === row.id ? "Saving…" : row.status === "ACTIVE" ? "Suspend" : "Reactivate"}
                    </button>
                    <button
                      type="button"
                      className={styles.dangerLink}
                      onClick={() => setBlocking(row)}
                      disabled={busyId !== null}
                      aria-label={`Permanent Block ${row.name}`}
                    >
                      Permanent Block
                    </button>
                  </>
                )}
              </div>
            </li>
          );
        })}
      </ul>
      {query && visible.length === 0 && rows.length > 0 ? <p className={styles.muted}>No organizations match “{filter}”.</p> : null}

      {blocking ? (
        <PermanentBlockDialog
          organization={blocking}
          onClose={() => setBlocking(null)}
          onBlocked={async (row) => {
            setBlocking(null);
            setNotice({ kind: "status", text: `${row.name} is now permanently blocked.` });
            await onChanged();
          }}
        />
      ) : null}
    </section>
  );
}

export function PermanentBlockDialog({
  organization,
  onClose,
  onBlocked,
}: {
  organization: PlatformOrganization;
  onClose: () => void;
  onBlocked: (row: PlatformOrganization) => Promise<void>;
}) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [reason, setReason] = useState("");
  const [confirmSlug, setConfirmSlug] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) {
      dialog.showModal();
    }
    return () => dialog?.close();
  }, []);

  const matches = confirmSlug.trim().toLowerCase() === organization.slug;
  const ready = matches && reason.trim().length > 0 && !submitting;

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!ready) {
      return;
    }
    setSubmitting(true);
    setError(null);
    const result = await platformWrite<PlatformOrganization>(
      `/api/bff/platform/organizations/${organization.id}/permanent-block`,
      "POST",
      { reason: reason.trim(), confirmSlug: confirmSlug.trim() },
    );
    setSubmitting(false);
    if (result.ok) {
      await onBlocked(result.data);
      return;
    }
    setError(describePlatformError(result.code, "The organization was not blocked. Try again."));
  }

  return (
    <dialog
      ref={dialogRef}
      className={styles.dialog}
      aria-labelledby="block-title"
      aria-describedby="block-description"
      onCancel={(event) => {
        if (submitting) {
          event.preventDefault();
          return;
        }
        onClose();
      }}
    >
      <form onSubmit={(event) => void onSubmit(event)}>
        <h2 id="block-title">
          <span aria-hidden="true">⛔ </span>Permanently block {organization.name}?
        </h2>
        <div id="block-description" className={styles.dialogWarning}>
          <p>
            <strong>This cannot be undone.</strong> Every member loses access immediately: sign-in, session refresh, invitations and all organization data.
          </p>
          <p>If you may need to restore access later, cancel and use <strong>Suspend</strong> instead.</p>
        </div>
        {error ? <p className={styles.errorBanner} role="alert">{error}</p> : null}
        <div className={styles.field}>
          <label htmlFor="block-reason">
            Reason<span className={styles.required} aria-hidden="true"> *</span>
          </label>
          <textarea
            id="block-reason"
            value={reason}
            maxLength={500}
            rows={3}
            onChange={(event) => setReason(event.target.value)}
            required
            aria-describedby="block-reason-hint"
            disabled={submitting}
          />
          <p id="block-reason-hint" className={styles.hint}>Recorded in the audit log with your name and the time.</p>
        </div>
        <div className={styles.field}>
          <label htmlFor="block-confirm">
            Type <code>{organization.slug}</code> to confirm
          </label>
          <input
            id="block-confirm"
            value={confirmSlug}
            autoComplete="off"
            spellCheck={false}
            onChange={(event) => setConfirmSlug(event.target.value)}
            aria-invalid={confirmSlug && !matches ? true : undefined}
            disabled={submitting}
          />
        </div>
        <div className={styles.dialogActions}>
          <button type="button" className={styles.secondaryButton} onClick={onClose} disabled={submitting}>
            Cancel
          </button>
          <button type="submit" className={styles.dangerButton} disabled={!ready} aria-disabled={!ready}>
            {submitting ? "Blocking…" : "Permanently block"}
          </button>
        </div>
      </form>
    </dialog>
  );
}
