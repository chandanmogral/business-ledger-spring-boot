"use client";

import { useState } from "react";
import { formatDateOnly } from "@/lib/dates";
import { describePlatformError, type PlatformOrganization } from "@/lib/platform-organizations";
import { PermanentBlockDialog, STATUS_TEXT } from "./OrganizationList";
import { platformWrite } from "./platform-fetch";
import styles from "./platform.module.css";

type Props = {
  organization: PlatformOrganization;
  /** Called with the organization after its status changed. */
  onChanged: (organization: PlatformOrganization) => Promise<void> | void;
};

/** Access status for one organization: reversible suspend / reactivate, and the irreversible permanent block. */
export function OrganizationStatusPanel({ organization, onChanged }: Props) {
  const [busy, setBusy] = useState(false);
  const [blocking, setBlocking] = useState(false);
  const [notice, setNotice] = useState<{ kind: "status" | "alert"; text: string } | null>(null);
  const status = STATUS_TEXT[organization.status];
  const blocked = organization.status === "PERMANENTLY_BLOCKED";
  const active = organization.status === "ACTIVE";

  async function toggleSuspension() {
    if (busy) {
      return;
    }
    const target = active ? "SUSPENDED" : "ACTIVE";
    setBusy(true);
    setNotice(null);
    const result = await platformWrite<PlatformOrganization>(
      `/api/bff/platform/organizations/${organization.id}`,
      "PATCH",
      { status: target },
    );
    setBusy(false);
    if (!result.ok) {
      setNotice({ kind: "alert", text: describePlatformError(result.code, "The status was not changed. Try again.") });
      return;
    }
    setNotice({ kind: "status", text: target === "ACTIVE" ? "Organization reactivated." : "Organization suspended." });
    await onChanged(result.data);
  }

  return (
    <section className={styles.card} aria-labelledby="access-status-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="access-status-heading">Access status</h2>
          <p>Suspension can be reversed. A permanent block cannot.</p>
        </div>
      </header>
      {notice ? (
        <p className={notice.kind === "status" ? styles.successBanner : styles.errorBanner} role={notice.kind}>
          {notice.text}
        </p>
      ) : null}
      <div className={styles.statusPanel}>
        <div className={styles.statusSummary}>
          <span className={`${styles.badge} ${styles[`badge_${organization.status}`]}`}>
            <span aria-hidden="true">{status.glyph}</span> {status.label}
          </span>
          <p>
            {blocked
              ? `Blocked${organization.permanentlyBlockedAt ? ` on ${formatDateOnly(organization.permanentlyBlockedAt.slice(0, 10))}` : ""}${
                  organization.permanentBlockReason ? ` · ${organization.permanentBlockReason}` : ""
                }`
              : status.detail}
          </p>
        </div>
        {blocked ? null : (
          <div className={styles.orgActions}>
            <button type="button" className={styles.secondaryButton} onClick={() => void toggleSuspension()} disabled={busy}>
              {busy ? "Saving…" : active ? "Suspend" : "Reactivate"}
            </button>
            <button type="button" className={styles.dangerLink} onClick={() => setBlocking(true)} disabled={busy}>
              Permanent Block
            </button>
          </div>
        )}
      </div>
      {blocking ? (
        <PermanentBlockDialog
          organization={organization}
          onClose={() => setBlocking(false)}
          onBlocked={async (row) => {
            setBlocking(false);
            setNotice({ kind: "status", text: "Organization permanently blocked." });
            await onChanged(row);
          }}
        />
      ) : null}
    </section>
  );
}
