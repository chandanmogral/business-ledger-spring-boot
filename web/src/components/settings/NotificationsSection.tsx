"use client";

import { useEffect, useState } from "react";
import { failureText, getJson, sendJson } from "./settings-fetch";
import styles from "./settings.module.css";

type NotificationSettings = {
  enabled: boolean;
  types: Array<{ type: string; enabled: boolean; enabledByDefault: boolean }>;
};

/** What each type means, in the order shown. Types the server adds later still show, with their raw name. */
const TYPE_LABELS: Record<string, { label: string; hint: string }> = {
  ENTRY_APPROVAL_REQUESTED: {
    label: "Entry waiting for approval",
    hint: "To everyone who may approve it, with the amount, ledger and business. Also sent when a corrected entry is resent.",
  },
  ENTRY_APPROVED: {
    label: "Entry approved and posted",
    hint: "To the entry's approvers and organization admins, except whoever gave the final approval.",
  },
  ENTRY_REJECTED: {
    label: "Entry rejected",
    hint: "To the entry's approvers and organization admins, except whoever rejected it.",
  },
  ENTRY_CHANGES_REQUESTED: {
    label: "Entry sent back for changes",
    hint: "To the entry's approvers and organization admins, except whoever sent it back.",
  },
  MEMBER_JOINED: {
    label: "New member",
    hint: "To organization admins when someone accepts an invitation or an admin adds a user.",
  },
};

type Props = { organizationId: string };

/**
 * Organization notification switches (ADR-0005). Organization admins only. Each switch saves on its own; notifications
 * missed while a switch was off are not sent later.
 */
export function NotificationsSection({ organizationId }: Props) {
  const [settings, setSettings] = useState<NotificationSettings | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ kind: "success" | "error"; text: string } | null>(null);
  const url = `/api/bff/admin/notification-settings?org=${encodeURIComponent(organizationId)}`;

  useEffect(() => {
    let cancelled = false;
    void getJson<NotificationSettings>(url).then((result) => {
      if (cancelled) return;
      if (result.ok) {
        setSettings(result.data);
      } else {
        setMessage({ kind: "error", text: failureText(result, "Notification settings could not be loaded.") });
      }
    });
    return () => {
      cancelled = true;
    };
  }, [url]);

  async function save(change: { enabled?: boolean; types?: Record<string, boolean> }, done: string) {
    setBusy(true);
    setMessage(null);
    const result = await sendJson<NotificationSettings>(url, "PATCH", change);
    setBusy(false);
    if (!result.ok) {
      setMessage({ kind: "error", text: failureText(result, "Notification settings were not saved. Try again.") });
      return;
    }
    setSettings(result.data);
    setMessage({ kind: "success", text: done });
  }

  return (
    <section id="notifications" className={styles.card} aria-labelledby="notifications-heading">
      <header className={styles.cardHeader}>
        <div>
          <h2 id="notifications-heading">Notifications</h2>
          <p>Tell admins when something needs them. They see notifications under the bell at the top of the page.</p>
        </div>
        <span className={styles.pill}>Admin only</span>
      </header>
      {message ? (
        <p className={message.kind === "success" ? styles.success : styles.error} role={message.kind === "success" ? "status" : "alert"}>
          {message.text}
        </p>
      ) : null}
      {settings === null && !message ? <p className={styles.muted}>Loading notification settings…</p> : null}
      {settings ? (
        <>
          <div className={styles.toggleRow}>
            <span className={styles.toggleText}>
              <strong id="ntf-enabled-label">Send notifications</strong>
              <span className={styles.hint} id="ntf-enabled-hint">
                On: admins are notified of the kinds switched on below. Off: nothing is sent, and nothing missed is sent
                later.
              </span>
            </span>
            <button
              type="button"
              role="switch"
              className={styles.switch}
              aria-checked={settings.enabled}
              aria-labelledby="ntf-enabled-label"
              aria-describedby="ntf-enabled-hint"
              disabled={busy}
              onClick={() =>
                void save(
                  { enabled: !settings.enabled },
                  settings.enabled ? "Notifications are off." : "Notifications are on.",
                )
              }
            />
          </div>

          <fieldset className={styles.stack} disabled={busy || !settings.enabled}>
            <legend className={styles.subheading}>What to send</legend>
            {!settings.enabled ? <p className={styles.hint}>Turn on notifications to choose what is sent.</p> : null}
            {settings.types.map((type) => {
              const text = TYPE_LABELS[type.type] ?? { label: type.type, hint: "" };
              const labelId = `ntf-${type.type}-label`;
              return (
                <div key={type.type} className={styles.toggleRow}>
                  <span className={styles.toggleText}>
                    <strong id={labelId}>{text.label}</strong>
                    {text.hint ? <span className={styles.hint}>{text.hint}</span> : null}
                  </span>
                  <button
                    type="button"
                    role="switch"
                    className={styles.switch}
                    aria-checked={type.enabled}
                    aria-labelledby={labelId}
                    disabled={busy || !settings.enabled}
                    onClick={() =>
                      void save(
                        { types: { [type.type]: !type.enabled } },
                        `${text.label}: ${type.enabled ? "off" : "on"}.`,
                      )
                    }
                  />
                </div>
              );
            })}
          </fieldset>
        </>
      ) : null}
    </section>
  );
}
