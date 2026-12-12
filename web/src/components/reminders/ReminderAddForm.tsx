"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { FormEvent, useMemo, useState } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { failureText, sendJson } from "@/components/settings/settings-fetch";
import {
  FREQUENCY_LABELS,
  REMINDER_FREQUENCIES,
  REMINDER_INTERVAL_MAX,
  REMINDER_NOTES_MAX,
  REMINDER_TITLE_MAX,
  buildReminderPayload,
  describeRepeat,
  emptyReminderForm,
  intervalUnit,
  validateReminder,
  type Reminder,
  type ReminderErrors,
  type ReminderForm,
  type ReminderFrequency,
} from "@/lib/reminders";
import platform from "@/components/platform/platform.module.css";
import styles from "./reminders.module.css";
import { formatWhen, storeReminderFlash } from "./RemindersWorkspace";

function todayIso(): string {
  const now = new Date();
  const local = new Date(now.getTime() - now.getTimezoneOffset() * 60_000);
  return local.toISOString().slice(0, 10);
}

/** The Add reminder page: what, how often, from when and at what time. Organization admins only. */
export function ReminderAddForm() {
  const router = useRouter();
  const { organizationId, capabilities, scopeStatus } = useShellScope();
  const isAdmin = capabilities.includes("admin.organization");
  const [form, setForm] = useState<ReminderForm>(() => emptyReminderForm(todayIso()));
  const [errors, setErrors] = useState<ReminderErrors>({});
  const [serverError, setServerError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const once = form.frequency === "ONCE";
  const interval = Number(form.interval) || 1;
  const summary = useMemo(
    () => `${describeRepeat(form.frequency, interval)} at ${form.time || "--:--"}, starting ${form.startDate || "…"}`,
    [form.frequency, interval, form.time, form.startDate],
  );

  function update<K extends keyof ReminderForm>(key: K, value: ReminderForm[K]) {
    setForm((current) => ({ ...current, [key]: value }));
    setErrors((current) => ({ ...current, [key]: undefined }));
  }

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!organizationId || saving) return;
    const found = validateReminder(form);
    setErrors(found);
    setServerError(null);
    if (Object.keys(found).length > 0) return;
    setSaving(true);
    const result = await sendJson<Reminder>(
      `/api/bff/admin/reminders?org=${encodeURIComponent(organizationId)}`,
      "POST",
      buildReminderPayload(form),
    );
    setSaving(false);
    if (!result.ok) {
      setServerError(failureText(result, "The reminder could not be saved. Try again."));
      return;
    }
    storeReminderFlash(`"${result.data.title}" — first reminder ${formatWhen(result.data.nextRunAt, result.data.timeZone)}.`);
    router.push("/reminders");
  }

  if (scopeStatus === "ok" && !isAdmin) {
    return (
      <main className={platform.page}>
        <header className={platform.pageHeader}>
          <h1>Add reminder</h1>
          <p>Only organization admins can set up reminders.</p>
        </header>
      </main>
    );
  }

  return (
    <main className={platform.page}>
      <nav aria-label="Breadcrumb" className={platform.breadcrumb}>
        <Link href="/reminders">Reminders</Link>
        <span aria-hidden="true"> / </span>
        <span aria-current="page">Add reminder</span>
      </nav>
      <header className={platform.pageHeader}>
        <p className={platform.eyebrow}>Administration</p>
        <h1>Add reminder</h1>
        <p>Every organization admin is notified on the web and in the app each time the reminder is due.</p>
      </header>
      <form className={platform.card} onSubmit={(event) => void submit(event)} noValidate>
        {serverError ? (
          <p className={platform.errorBanner} role="alert">
            {serverError}
          </p>
        ) : null}
        <div className={platform.fieldGrid}>
          <div className={`${platform.field} ${platform.fieldWide}`}>
            <label htmlFor="reminder-title">
              Title <span className={platform.required}>*</span>
            </label>
            <input
              id="reminder-title"
              value={form.title}
              maxLength={REMINDER_TITLE_MAX}
              placeholder="Vehicle emission test"
              aria-invalid={errors.title ? true : undefined}
              aria-describedby={errors.title ? "reminder-title-error" : undefined}
              onChange={(event) => update("title", event.target.value)}
            />
            {errors.title ? (
              <p id="reminder-title-error" className={platform.fieldError}>
                {errors.title}
              </p>
            ) : null}
          </div>
          <div className={`${platform.field} ${platform.fieldWide}`}>
            <label htmlFor="reminder-notes">
              Notes <span className={platform.optional}>(optional)</span>
            </label>
            <textarea
              id="reminder-notes"
              rows={3}
              value={form.notes}
              maxLength={REMINDER_NOTES_MAX}
              placeholder="Shown in the notification, e.g. which vehicle and where to book"
              aria-invalid={errors.notes ? true : undefined}
              onChange={(event) => update("notes", event.target.value)}
            />
            {errors.notes ? <p className={platform.fieldError}>{errors.notes}</p> : null}
          </div>
          <div className={platform.field}>
            <label htmlFor="reminder-frequency">
              Repeats <span className={platform.required}>*</span>
            </label>
            <select
              id="reminder-frequency"
              value={form.frequency}
              onChange={(event) => update("frequency", event.target.value as ReminderFrequency)}
            >
              {REMINDER_FREQUENCIES.map((frequency) => (
                <option key={frequency} value={frequency}>
                  {FREQUENCY_LABELS[frequency]}
                </option>
              ))}
            </select>
          </div>
          {once ? null : (
            <div className={platform.field}>
              <label htmlFor="reminder-interval">
                Every <span className={platform.required}>*</span>
              </label>
              <div className={styles.repeatRow}>
                <input
                  id="reminder-interval"
                  type="number"
                  inputMode="numeric"
                  min={1}
                  max={REMINDER_INTERVAL_MAX}
                  value={form.interval}
                  aria-invalid={errors.interval ? true : undefined}
                  onChange={(event) => update("interval", event.target.value)}
                />
                <span>{intervalUnit(form.frequency, interval)}</span>
              </div>
              {errors.interval ? <p className={platform.fieldError}>{errors.interval}</p> : null}
            </div>
          )}
          <div className={platform.field}>
            <label htmlFor="reminder-start">
              {once ? "Date" : "Start date"} <span className={platform.required}>*</span>
            </label>
            <input
              id="reminder-start"
              type="date"
              value={form.startDate}
              aria-invalid={errors.startDate ? true : undefined}
              onChange={(event) => update("startDate", event.target.value)}
            />
            {errors.startDate ? <p className={platform.fieldError}>{errors.startDate}</p> : null}
          </div>
          <div className={platform.field}>
            <label htmlFor="reminder-time">
              Time <span className={platform.required}>*</span>
            </label>
            <input
              id="reminder-time"
              type="time"
              value={form.time}
              aria-invalid={errors.time ? true : undefined}
              onChange={(event) => update("time", event.target.value)}
            />
            {errors.time ? <p className={platform.fieldError}>{errors.time}</p> : null}
          </div>
          {once ? null : (
            <div className={platform.field}>
              <label htmlFor="reminder-end">
                End date <span className={platform.optional}>(optional)</span>
              </label>
              <input
                id="reminder-end"
                type="date"
                value={form.endDate}
                min={form.startDate || undefined}
                aria-invalid={errors.endDate ? true : undefined}
                onChange={(event) => update("endDate", event.target.value)}
              />
              {errors.endDate ? (
                <p className={platform.fieldError}>{errors.endDate}</p>
              ) : (
                <p className={platform.hint}>Leave empty to repeat until you pause or delete it.</p>
              )}
            </div>
          )}
        </div>
        <div className={platform.formFooter}>
          <p>{summary}. Times are in the organization’s timezone.</p>
          <Link href="/reminders" className={platform.secondaryButton}>
            Cancel
          </Link>
          <button type="submit" className={platform.primaryButton} disabled={saving || !organizationId}>
            {saving ? "Saving…" : "Save reminder"}
          </button>
        </div>
      </form>
    </main>
  );
}
