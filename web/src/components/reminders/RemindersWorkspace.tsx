"use client";
/* eslint-disable react-hooks/set-state-in-effect -- the flash banner and scope-keyed BFF loads set UI state */

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { failureText, getJson, sendJson } from "@/components/settings/settings-fetch";
import { describeRepeat, type Reminder, type ReminderList } from "@/lib/reminders";
import platform from "@/components/platform/platform.module.css";
import styles from "./reminders.module.css";

const FLASH_KEY = "bl.reminders.created";
const STATUS_LABELS: Record<Reminder["status"], string> = {
  SCHEDULED: "Scheduled",
  PAUSED: "Paused",
  COMPLETED: "Completed",
};

/** Set by the add page so the list can confirm what was scheduled. */
export function storeReminderFlash(title: string) {
  try {
    sessionStorage.setItem(FLASH_KEY, title);
  } catch {
    // Storage unavailable: the list simply shows no banner.
  }
}

function takeReminderFlash(): string | null {
  try {
    const value = sessionStorage.getItem(FLASH_KEY);
    sessionStorage.removeItem(FLASH_KEY);
    return value;
  } catch {
    return null;
  }
}

export function formatWhen(iso: string | null, timeZone: string): string {
  if (!iso) {
    return "—";
  }
  return new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short", timeZone }).format(new Date(iso));
}

function formatDate(date: string): string {
  return new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeZone: "UTC" }).format(new Date(`${date}T00:00:00Z`));
}

/** The Reminders page: every reminder in the organization, with pause, resume and delete. Organization admins only. */
export function RemindersWorkspace() {
  const { organizationId, scopeStatus, capabilities } = useShellScope();
  const isAdmin = capabilities.includes("admin.organization");
  const [list, setList] = useState<ReminderList | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<string | null>(null);
  const [busyId, setBusyId] = useState<string | null>(null);
  const base = organizationId ? `/api/bff/admin/reminders` : null;
  const query = organizationId ? `?org=${encodeURIComponent(organizationId)}` : "";

  const load = useCallback(async () => {
    if (!base) return;
    const result = await getJson<ReminderList>(`${base}${query}`);
    if (result.ok) {
      setList(result.data);
      setError(null);
    } else {
      setError(failureText(result, "Reminders could not be loaded. Refresh the page to try again."));
    }
  }, [base, query]);

  useEffect(() => {
    setCreated(takeReminderFlash());
  }, []);

  useEffect(() => {
    if (scopeStatus === "ok" && isAdmin) {
      void load();
    }
  }, [scopeStatus, isAdmin, load]);

  async function act(reminder: Reminder, action: "pause" | "resume" | "delete") {
    if (!base) return;
    if (action === "delete" && !window.confirm(`Delete the reminder "${reminder.title}"? This cannot be undone.`)) {
      return;
    }
    setBusyId(reminder.id);
    const url = action === "delete" ? `${base}/${reminder.id}${query}` : `${base}/${reminder.id}/${action}${query}`;
    const result = await sendJson<Reminder>(url, action === "delete" ? "DELETE" : "POST", {});
    setBusyId(null);
    if (!result.ok) {
      setError(failureText(result, "The reminder could not be changed. Try again."));
      return;
    }
    setCreated(null);
    await load();
  }

  if (scopeStatus === "ok" && !isAdmin) {
    return (
      <main className={platform.page}>
        <header className={platform.pageHeader}>
          <h1>Reminders</h1>
          <p>Only organization admins can see and set up reminders.</p>
        </header>
      </main>
    );
  }

  const timeZone = list?.timeZone ?? "Asia/Kolkata";

  return (
    <main className={platform.page}>
      <header className={`${platform.pageHeader} ${platform.pageHeaderWithAction}`}>
        <div>
          <p className={platform.eyebrow}>Administration</p>
          <h1>Reminders</h1>
          <p>
            Reminders for things you need to do, such as a yearly vehicle emission test or a daily payment review. When one
            is due, every organization admin gets a notification on the web and in the app. Times are in {timeZone}.
          </p>
        </div>
        <Link href="/reminders/new" className={platform.primaryButton}>
          <span aria-hidden="true">+</span>Add reminder
        </Link>
      </header>
      {created ? (
        <p className={platform.successBanner} role="status">
          <strong>Reminder scheduled.</strong> {created}
        </p>
      ) : null}
      {error ? (
        <p className={platform.errorBanner} role="alert">
          {error}
        </p>
      ) : null}
      {list === null && !error ? <p className={platform.muted}>Loading reminders…</p> : null}
      {list && list.items.length === 0 ? (
        <div className={platform.emptyState}>
          <strong>No reminders yet</strong>
          <span>
            Add one for anything that comes round again: renewals, inspections, reviews. <Link href="/reminders/new">Add reminder</Link>
          </span>
        </div>
      ) : null}
      {list && list.items.length > 0 ? (
        <ul className={styles.list} aria-label="Reminders">
          {list.items.map((reminder) => (
            <li key={reminder.id} className={`${styles.row} ${reminder.status === "SCHEDULED" ? "" : styles.rowMuted}`}>
              <div className={styles.identity}>
                <strong>{reminder.title}</strong>
                <span className={`${styles.badge} ${styles[`badge_${reminder.status}`]}`}>{STATUS_LABELS[reminder.status]}</span>
                <span className={platform.muted}>
                  {describeRepeat(reminder.frequency, reminder.interval)} at {reminder.time}
                </span>
                {reminder.notes ? <p className={styles.notes}>{reminder.notes}</p> : null}
              </div>
              <dl className={styles.facts}>
                <div>
                  <dt>Next reminder</dt>
                  <dd>{reminder.status === "SCHEDULED" ? formatWhen(reminder.nextRunAt, timeZone) : "—"}</dd>
                </div>
                <div>
                  <dt>Starts</dt>
                  <dd>{formatDate(reminder.startDate)}</dd>
                </div>
                <div>
                  <dt>Ends</dt>
                  <dd>{reminder.endDate ? formatDate(reminder.endDate) : reminder.frequency === "ONCE" ? "—" : "Never"}</dd>
                </div>
                <div>
                  <dt>Last sent</dt>
                  <dd>
                    {reminder.lastSentAt ? `${formatWhen(reminder.lastSentAt, timeZone)} (${reminder.sentCount}×)` : "Not yet"}
                  </dd>
                </div>
              </dl>
              <div className={styles.actions}>
                {reminder.status === "SCHEDULED" ? (
                  <button
                    type="button"
                    className={platform.secondaryButton}
                    disabled={busyId === reminder.id}
                    onClick={() => void act(reminder, "pause")}
                  >
                    Pause
                  </button>
                ) : null}
                {reminder.status === "PAUSED" ? (
                  <button
                    type="button"
                    className={platform.secondaryButton}
                    disabled={busyId === reminder.id}
                    onClick={() => void act(reminder, "resume")}
                  >
                    Resume
                  </button>
                ) : null}
                <button
                  type="button"
                  className={platform.dangerLink}
                  disabled={busyId === reminder.id}
                  onClick={() => void act(reminder, "delete")}
                  aria-label={`Delete ${reminder.title}`}
                >
                  Delete
                </button>
              </div>
            </li>
          ))}
        </ul>
      ) : null}
    </main>
  );
}
