"use client";

import { useEffect, useMemo, useState } from "react";
import { failureText, getJson, sendJson } from "./settings-fetch";
import styles from "./settings.module.css";

type Configuration = {
  timezone: string;
  ledgerLoggerEntryApprovalRequired: boolean;
  entryApprovalEnforced: boolean;
  updatedAt: string | null;
};

function timezones(current: string): string[] {
  const supported =
    typeof Intl !== "undefined" && "supportedValuesOf" in Intl
      ? (Intl as unknown as { supportedValuesOf: (key: string) => string[] }).supportedValuesOf("timeZone")
      : [];
  return supported.includes(current) ? supported : [current, ...supported];
}

type Props = {
  organizationId: string;
  organizationName: string;
};

/**
 * Organization configuration. Rendered only for organization admins of the organization in scope; the BFF and the
 * API refuse everyone else as well.
 */
export function OrganizationSection({ organizationId, organizationName }: Props) {
  const [saved, setSaved] = useState<Configuration | null>(null);
  const [draft, setDraft] = useState<Configuration | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ kind: "success" | "error"; text: string } | null>(null);
  const url = `/api/bff/admin/organization-settings?org=${encodeURIComponent(organizationId)}`;

  useEffect(() => {
    let cancelled = false;
    void getJson<Configuration>(url).then((result) => {
      if (cancelled) {
        return;
      }
      if (result.ok) {
        setSaved(result.data);
        setDraft(result.data);
        setMessage(null);
      } else {
        setMessage({ kind: "error", text: failureText(result, "Organization settings could not be loaded.") });
      }
    });
    return () => {
      cancelled = true;
    };
  }, [url]);

  const zones = useMemo(() => (draft ? timezones(draft.timezone) : []), [draft]);
  const dirty =
    saved !== null &&
    draft !== null &&
    (saved.timezone !== draft.timezone || saved.ledgerLoggerEntryApprovalRequired !== draft.ledgerLoggerEntryApprovalRequired);

  async function save() {
    if (!saved || !draft) {
      return;
    }
    const change: Record<string, unknown> = {};
    if (draft.timezone !== saved.timezone) {
      change.timezone = draft.timezone;
    }
    if (draft.ledgerLoggerEntryApprovalRequired !== saved.ledgerLoggerEntryApprovalRequired) {
      change.ledgerLoggerEntryApprovalRequired = draft.ledgerLoggerEntryApprovalRequired;
    }
    setBusy(true);
    setMessage(null);
    const result = await sendJson<Configuration>(url, "PATCH", change);
    setBusy(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: failureText(result, "Organization settings were not saved. Try again.") });
      return;
    }
    setSaved(result.data);
    setDraft(result.data);
    setMessage({ kind: "success", text: "Organization settings saved." });
  }

  return (
    <section id="organization" className={styles.card} aria-labelledby="organization-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="organization-heading">Organization · {organizationName}</h2>
          <p>Applies to everyone in this organization. Only organization admins can see or change these settings.</p>
        </div>
        <span className={styles.pill}>Admin only</span>
      </header>
      {message ? (
        <p className={message.kind === "success" ? styles.success : styles.error} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}
      {draft === null && !message ? <p className={styles.muted}>Loading organization settings…</p> : null}
      {draft ? (
        <>
          <div className={styles.grid}>
            <div className={styles.field}>
              <label htmlFor="org-timezone">Timezone</label>
              <select
                id="org-timezone"
                value={draft.timezone}
                onChange={(event) => setDraft({ ...draft, timezone: event.target.value })}
                aria-describedby="org-timezone-hint"
                disabled={busy}
              >
                {zones.map((zone) => (
                  <option key={zone} value={zone}>
                    {zone.replaceAll("_", " ")}
                  </option>
                ))}
              </select>
              <p id="org-timezone-hint" className={styles.hint}>
                Decides which calendar day an entry falls on in reports and statements.
              </p>
            </div>
          </div>

          <hr className={styles.divider} />
          <h3 className={styles.subheading}>Approvals</h3>
          <div className={styles.toggleRow}>
            <span className={styles.toggleText}>
              <strong id="org-approval-label">Ledger logger entries need approval</strong>
              <span className={styles.hint} id="org-approval-hint">
                Entries posted by ledger loggers wait until a business admin of that business or an organization admin
                approves them.
              </span>
            </span>
            <button
              type="button"
              role="switch"
              className={styles.switch}
              aria-checked={draft.ledgerLoggerEntryApprovalRequired}
              aria-labelledby="org-approval-label"
              aria-describedby="org-approval-hint org-approval-status"
              disabled={busy}
              onClick={() => setDraft({ ...draft, ledgerLoggerEntryApprovalRequired: !draft.ledgerLoggerEntryApprovalRequired })}
            />
          </div>
          {draft.entryApprovalEnforced ? null : (
            <p id="org-approval-status" className={styles.notice}>
              <strong>Not active yet.</strong> This choice is saved now, but entries are not held for approval until the approval
              flow is released. Ledger loggers can keep posting as before.
            </p>
          )}

          <div className={styles.actions}>
            <button type="button" className={styles.secondary} onClick={() => setDraft(saved)} disabled={!dirty || busy}>
              Discard changes
            </button>
            <button type="button" className={styles.primary} onClick={() => void save()} disabled={!dirty || busy}>
              {busy ? "Saving…" : "Save organization settings"}
            </button>
          </div>
        </>
      ) : null}
    </section>
  );
}
