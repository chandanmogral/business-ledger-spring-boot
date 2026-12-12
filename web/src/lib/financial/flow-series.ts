import { paiseToBigInt } from "../money";
import { countsAsPostedVolume, type VolumeEntry } from "./activity-volume";

export type FlowGranularity = "day" | "week" | "month";

/** Amounts are in paise. Bills and payments belong to payable ledgers; invoices and receipts to receivable ones. */
export type FlowBucket = {
  key: string;
  /** Short axis label, e.g. "5 Dec", "w/c 2 Dec", "Dec 26". */
  label: string;
  /** Longer label for the tooltip, e.g. "Thu, 5 Dec 2026". */
  longLabel: string;
  invoiced: bigint;
  collected: bigint;
  billed: bigint;
  paid: bigint;
  entryCount: number;
};

export type FlowTotals = {
  invoiced: bigint;
  collected: bigint;
  billed: bigint;
  paid: bigint;
  adjustments: number;
};

export type FlowSeries = {
  granularity: FlowGranularity;
  buckets: FlowBucket[];
  totals: FlowTotals;
};

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
const WEEKDAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

function parse(iso: string): Date {
  const [y, m, d] = iso.split("-").map(Number);
  return new Date(Date.UTC(y, m - 1, d));
}

function iso(date: Date): string {
  return date.toISOString().slice(0, 10);
}

function daysBetween(from: string, to: string): number {
  return Math.round((parse(to).getTime() - parse(from).getTime()) / 86_400_000) + 1;
}

export function granularityFor(from: string, to: string): FlowGranularity {
  const days = daysBetween(from, to);
  if (days <= 45) return "day";
  if (days <= 190) return "week";
  return "month";
}

/** Start of the bucket that holds `date` (weeks start on Monday). */
function bucketStart(date: Date, granularity: FlowGranularity): Date {
  if (granularity === "day") return date;
  if (granularity === "month") return new Date(Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), 1));
  const offset = (date.getUTCDay() + 6) % 7;
  return new Date(date.getTime() - offset * 86_400_000);
}

function nextBucket(date: Date, granularity: FlowGranularity): Date {
  if (granularity === "day") return new Date(date.getTime() + 86_400_000);
  if (granularity === "week") return new Date(date.getTime() + 7 * 86_400_000);
  return new Date(Date.UTC(date.getUTCFullYear(), date.getUTCMonth() + 1, 1));
}

function labels(start: Date, granularity: FlowGranularity): { label: string; longLabel: string } {
  const day = start.getUTCDate();
  const month = MONTHS[start.getUTCMonth()];
  const year = start.getUTCFullYear();
  if (granularity === "day") {
    return { label: `${day} ${month}`, longLabel: `${WEEKDAYS[start.getUTCDay()]}, ${day} ${month} ${year}` };
  }
  if (granularity === "week") {
    const end = new Date(start.getTime() + 6 * 86_400_000);
    return {
      label: `${day} ${month}`,
      longLabel: `Week of ${day} ${month} – ${end.getUTCDate()} ${MONTHS[end.getUTCMonth()]} ${end.getUTCFullYear()}`,
    };
  }
  return { label: `${month} ${String(year).slice(2)}`, longLabel: `${month} ${year}` };
}

/**
 * Money in and out over the selected dates, bucketed by day, week or month to suit the range length.
 * Every bucket in the range is present, so quiet days show as gaps rather than disappearing.
 * Openings, reversals, reversed originals and transfers are left out; credit and debit notes are
 * counted as adjustments but not plotted.
 */
export function flowSeries(
  entries: VolumeEntry[],
  directionByLedgerId: ReadonlyMap<string, "RECEIVABLE" | "PAYABLE" | null>,
  from: string,
  to: string,
): FlowSeries {
  const granularity = granularityFor(from, to);
  const buckets: FlowBucket[] = [];
  const index = new Map<string, FlowBucket>();
  const end = parse(to);
  for (let cursor = bucketStart(parse(from), granularity); cursor <= end; cursor = nextBucket(cursor, granularity)) {
    const key = iso(cursor);
    const bucket: FlowBucket = {
      key,
      ...labels(cursor, granularity),
      invoiced: BigInt(0),
      collected: BigInt(0),
      billed: BigInt(0),
      paid: BigInt(0),
      entryCount: 0,
    };
    buckets.push(bucket);
    index.set(key, bucket);
    if (buckets.length > 400) break;
  }
  const totals: FlowTotals = { invoiced: BigInt(0), collected: BigInt(0), billed: BigInt(0), paid: BigInt(0), adjustments: 0 };
  for (const entry of entries) {
    if (!countsAsPostedVolume(entry) || entry.amountPaise == null) continue;
    const direction = directionByLedgerId.get(entry.ledgerId);
    if (direction !== "RECEIVABLE" && direction !== "PAYABLE") continue;
    if (!/^\d{4}-\d{2}-\d{2}$/.test(entry.entryDate)) continue;
    const bucket = index.get(iso(bucketStart(parse(entry.entryDate), granularity)));
    if (!bucket) continue;
    const amount = paiseToBigInt(entry.amountPaise);
    const field = measureFor(direction, entry.entryEvent);
    if (field === "adjustment") {
      totals.adjustments += 1;
      bucket.entryCount += 1;
      continue;
    }
    if (!field) continue;
    bucket[field] += amount;
    totals[field] += amount;
    bucket.entryCount += 1;
  }
  return { granularity, buckets, totals };
}

function measureFor(
  direction: "RECEIVABLE" | "PAYABLE",
  event: string,
): "invoiced" | "collected" | "billed" | "paid" | "adjustment" | null {
  if (direction === "RECEIVABLE") {
    if (event === "INVOICE") return "invoiced";
    if (event === "RECEIPT") return "collected";
    if (event === "CREDIT_NOTE") return "adjustment";
    return null;
  }
  if (event === "BILL") return "billed";
  if (event === "PAYMENT") return "paid";
  if (event === "DEBIT_NOTE") return "adjustment";
  return null;
}

/** Paise to rupees as a JS number, for chart geometry only (never for display of exact amounts). */
export function paiseToRupeeNumber(paise: bigint): number {
  return Number(paise) / 100;
}

/** Compact Indian rupee label for axes: ₹950, ₹12k, ₹1.5L, ₹2.3Cr. */
export function compactInr(rupees: number): string {
  const sign = rupees < 0 ? "−" : "";
  const value = Math.abs(rupees);
  const trim = (n: number) => (n >= 10 ? Math.round(n).toString() : n.toFixed(1).replace(/\.0$/, ""));
  if (value >= 1e7) return `${sign}₹${trim(value / 1e7)}Cr`;
  if (value >= 1e5) return `${sign}₹${trim(value / 1e5)}L`;
  if (value >= 1e3) return `${sign}₹${trim(value / 1e3)}k`;
  return `${sign}₹${Math.round(value)}`;
}

/** A "nice" axis maximum (1, 2, 2.5, 5 × 10^n) at or above `value`. */
export function niceCeil(value: number): number {
  if (value <= 0) return 0;
  const exponent = Math.floor(Math.log10(value));
  const base = 10 ** exponent;
  for (const step of [1, 2, 2.5, 5, 10]) {
    if (step * base >= value) return step * base;
  }
  return 10 * base;
}

/** Share of `part` in `whole`, as a whole percent; null when `whole` is zero. */
export function percentOf(part: bigint, whole: bigint): number | null {
  if (whole <= BigInt(0)) return null;
  return Number((part * BigInt(1000)) / whole) / 10;
}
