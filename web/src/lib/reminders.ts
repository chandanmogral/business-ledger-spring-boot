/** Admin reminders: shared types, form validation and plain-language descriptions (client and BFF). */

export const REMINDER_FREQUENCIES = ["ONCE", "DAILY", "WEEKLY", "MONTHLY", "YEARLY"] as const;
export type ReminderFrequency = (typeof REMINDER_FREQUENCIES)[number];

export const REMINDER_TITLE_MAX = 120;
export const REMINDER_NOTES_MAX = 1000;
export const REMINDER_INTERVAL_MAX = 365;

export type ReminderStatus = "SCHEDULED" | "PAUSED" | "COMPLETED";

export type Reminder = {
  id: string;
  title: string;
  notes: string | null;
  frequency: ReminderFrequency;
  interval: number;
  startDate: string;
  time: string;
  endDate: string | null;
  timeZone: string;
  status: ReminderStatus;
  nextRunAt: string | null;
  lastSentAt: string | null;
  sentCount: number;
  createdByName: string | null;
  createdAt: string;
};

export type ReminderList = { timeZone: string; items: Reminder[] };

export type ReminderPayload = {
  title: string;
  notes: string | null;
  frequency: ReminderFrequency;
  interval: number;
  startDate: string;
  time: string;
  endDate: string | null;
};

export type ReminderForm = {
  title: string;
  notes: string;
  frequency: ReminderFrequency;
  interval: string;
  startDate: string;
  time: string;
  endDate: string;
};

export type ReminderField = keyof ReminderForm;
export type ReminderErrors = Partial<Record<ReminderField, string>>;

export const FREQUENCY_LABELS: Record<ReminderFrequency, string> = {
  ONCE: "Once",
  DAILY: "Daily",
  WEEKLY: "Weekly",
  MONTHLY: "Monthly",
  YEARLY: "Yearly",
};

const UNITS: Record<Exclude<ReminderFrequency, "ONCE">, string> = {
  DAILY: "day",
  WEEKLY: "week",
  MONTHLY: "month",
  YEARLY: "year",
};

const DATE = /^\d{4}-\d{2}-\d{2}$/;
const TIME = /^([01]\d|2[0-3]):[0-5]\d$/;

function isValidDate(value: string): boolean {
  if (!DATE.test(value)) {
    return false;
  }
  const parsed = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(parsed.getTime()) && parsed.toISOString().slice(0, 10) === value;
}

export function emptyReminderForm(today: string): ReminderForm {
  return { title: "", notes: "", frequency: "YEARLY", interval: "1", startDate: today, time: "09:00", endDate: "" };
}

/** "day" / "days" for the interval field's suffix. */
export function intervalUnit(frequency: ReminderFrequency, interval: number): string {
  if (frequency === "ONCE") {
    return "";
  }
  return interval === 1 ? UNITS[frequency] : `${UNITS[frequency]}s`;
}

/** "Every year", "Every 2 weeks", "Once". */
export function describeRepeat(frequency: ReminderFrequency, interval: number): string {
  if (frequency === "ONCE") {
    return "Once";
  }
  return interval === 1 ? `Every ${UNITS[frequency]}` : `Every ${interval} ${UNITS[frequency]}s`;
}

/** Field errors for the add form; empty when it can be sent. Dates in the past are checked by the server. */
export function validateReminder(form: ReminderForm): ReminderErrors {
  const errors: ReminderErrors = {};
  const title = form.title.trim();
  if (!title) {
    errors.title = "Enter a title.";
  } else if (title.length > REMINDER_TITLE_MAX) {
    errors.title = `Use at most ${REMINDER_TITLE_MAX} characters.`;
  }
  if (form.notes.trim().length > REMINDER_NOTES_MAX) {
    errors.notes = `Use at most ${REMINDER_NOTES_MAX} characters.`;
  }
  if (form.frequency !== "ONCE") {
    const interval = Number(form.interval);
    if (!Number.isInteger(interval) || interval < 1 || interval > REMINDER_INTERVAL_MAX) {
      errors.interval = `Enter a whole number from 1 to ${REMINDER_INTERVAL_MAX}.`;
    }
  }
  if (!isValidDate(form.startDate)) {
    errors.startDate = "Choose a date.";
  }
  if (!TIME.test(form.time)) {
    errors.time = "Choose a time.";
  }
  if (form.frequency !== "ONCE" && form.endDate) {
    if (!isValidDate(form.endDate)) {
      errors.endDate = "Choose a valid date or leave it empty.";
    } else if (isValidDate(form.startDate) && form.endDate < form.startDate) {
      errors.endDate = "The end date cannot be before the start date.";
    }
  }
  return errors;
}

export function buildReminderPayload(form: ReminderForm): ReminderPayload {
  const once = form.frequency === "ONCE";
  return {
    title: form.title.trim(),
    notes: form.notes.trim() || null,
    frequency: form.frequency,
    interval: once ? 1 : Number(form.interval),
    startDate: form.startDate,
    time: form.time,
    endDate: once || !form.endDate ? null : form.endDate,
  };
}

/** The BFF's gate: the exact payload shape, or null. Spring validates again. */
export function sanitizeReminderPayload(raw: unknown): ReminderPayload | null {
  if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
    return null;
  }
  const allowed = new Set(["title", "notes", "frequency", "interval", "startDate", "time", "endDate"]);
  const body = raw as Record<string, unknown>;
  if (Object.keys(body).some((key) => !allowed.has(key))) {
    return null;
  }
  const { title, notes, frequency, interval, startDate, time, endDate } = body;
  if (typeof title !== "string" || title.trim().length === 0 || title.length > REMINDER_TITLE_MAX * 2) return null;
  if (notes !== null && notes !== undefined && (typeof notes !== "string" || notes.length > REMINDER_NOTES_MAX * 2)) {
    return null;
  }
  if (typeof frequency !== "string" || !(REMINDER_FREQUENCIES as readonly string[]).includes(frequency)) return null;
  if (typeof interval !== "number" || !Number.isInteger(interval) || interval < 1 || interval > REMINDER_INTERVAL_MAX) {
    return null;
  }
  if (typeof startDate !== "string" || !isValidDate(startDate)) return null;
  if (typeof time !== "string" || !TIME.test(time)) return null;
  if (endDate !== null && endDate !== undefined && (typeof endDate !== "string" || !isValidDate(endDate))) return null;
  return {
    title,
    notes: typeof notes === "string" ? notes : null,
    frequency: frequency as ReminderFrequency,
    interval,
    startDate,
    time,
    endDate: typeof endDate === "string" ? endDate : null,
  };
}
