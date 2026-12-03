const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;

export function isIsoDateOnly(value: string): boolean {
  return ISO_DATE.test(value);
}

/** Display a calendar date from the API without timezone shifting. */
export function formatDateOnly(value: string, locale = "en-IN"): string {
  if (!isIsoDateOnly(value)) {
    return value;
  }
  const [year, month, day] = value.split("-").map((part) => Number(part));
  const utc = new Date(Date.UTC(year, month - 1, day));
  return new Intl.DateTimeFormat(locale, {
    timeZone: "UTC",
    year: "numeric",
    month: "short",
    day: "numeric",
  }).format(utc);
}

export function validateDateRange(from: string, to: string): string | null {
  if (!isIsoDateOnly(from) || !isIsoDateOnly(to)) {
    return "Use YYYY-MM-DD dates.";
  }
  if (from > to) {
    return "Start date must be on or before end date.";
  }
  return null;
}

export function todayIsoDateOnly(): string {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, "0");
  const d = String(now.getDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}