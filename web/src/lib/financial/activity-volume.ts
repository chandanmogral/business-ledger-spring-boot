import { paiseToBigInt, sumPaise } from "../money";

export type VolumeEntry = {
  ledgerId: string;
  entryDate: string;
  entryEvent: string;
  amountPaise: string | null;
  reversesEntryId: string | null;
  reversedByEntryId: string | null;
};

export type MonthVolume = {
  month: string;
  label: string;
  receivablePaise: string;
  payablePaise: string;
};

const MONTHS = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/**
 * Posted volume by month, matching the Flutter overview chart.
 * Openings, reversals, and reversed originals are left out. The amount is the entry amount,
 * grouped by the ledger's purpose. It is not the outstanding balance.
 */
export function monthlyPostedVolume(
  entries: VolumeEntry[],
  directionByLedgerId: ReadonlyMap<string, "RECEIVABLE" | "PAYABLE" | null>,
): MonthVolume[] {
  const buckets = new Map<string, { receivable: string[]; payable: string[] }>();
  for (const entry of entries) {
    if (!countsAsPostedVolume(entry)) continue;
    const direction = directionByLedgerId.get(entry.ledgerId);
    if (direction !== "RECEIVABLE" && direction !== "PAYABLE") continue;
    if (entry.amountPaise == null) continue;
    const month = entry.entryDate.slice(0, 7);
    if (!/^\d{4}-\d{2}$/.test(month)) continue;
    const bucket = buckets.get(month) ?? { receivable: [], payable: [] };
    if (direction === "RECEIVABLE") bucket.receivable.push(entry.amountPaise);
    else bucket.payable.push(entry.amountPaise);
    buckets.set(month, bucket);
  }
  return [...buckets.entries()]
    .sort(([left], [right]) => left.localeCompare(right))
    .map(([month, bucket]) => ({
      month,
      label: monthLabel(month),
      receivablePaise: sumPaise(bucket.receivable),
      payablePaise: sumPaise(bucket.payable),
    }));
}

export function countsAsPostedVolume(entry: VolumeEntry): boolean {
  if (entry.reversesEntryId || entry.reversedByEntryId) return false;
  return entry.entryEvent !== "OPENING";
}

export function barHeightPercent(paise: string, maxPaise: string): number {
  const value = paiseToBigInt(paise);
  const max = paiseToBigInt(maxPaise);
  if (value <= BigInt(0) || max <= BigInt(0)) return 0;
  return Number((value * BigInt(10000)) / max) / 100;
}

export function volumeMaxPaise(months: MonthVolume[]): string {
  let max = BigInt(0);
  for (const month of months) {
    const receivable = paiseToBigInt(month.receivablePaise);
    const payable = paiseToBigInt(month.payablePaise);
    if (receivable > max) max = receivable;
    if (payable > max) max = payable;
  }
  return max.toString();
}

function monthLabel(month: string): string {
  const monthIndex = Number(month.slice(5, 7)) - 1;
  const name = MONTHS[monthIndex] ?? month;
  return `${name} ${month.slice(0, 4)}`;
}
