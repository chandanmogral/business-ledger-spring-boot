import { paiseToBigInt, sumPaise } from "../money";

export type LedgerBalanceInput = {
  direction: "RECEIVABLE" | "PAYABLE" | null;
  balancePaise: string;
};

/**
 * Receivable and payable balances are current outstanding amounts on each ledger's primary account.
 * Receivable uses debits minus credits. Payable uses credits minus debits. Both are positive when
 * the balance is outstanding. A negative figure stays on that ledger's classified side.
 * Net position is receivable outstanding minus payable outstanding.
 * This is not the reports overview total, which adds those two figures together.
 * Ledgers with no stored purpose are counted separately and are not added to either side.
 */
export type BalanceSummary = {
  receivablePaise: string;
  receivableLedgerCount: number;
  payablePaise: string;
  payableLedgerCount: number;
  netPaise: string;
  ledgerCount: number;
  unclassifiedLedgerCount: number;
};

export function summarizeLedgerBalances(ledgers: LedgerBalanceInput[]): BalanceSummary | null {
  try {
    const receivable = ledgers.filter((ledger) => ledger.direction === "RECEIVABLE");
    const payable = ledgers.filter((ledger) => ledger.direction === "PAYABLE");
    const receivablePaise = sumPaise(receivable.map((ledger) => ledger.balancePaise));
    const payablePaise = sumPaise(payable.map((ledger) => ledger.balancePaise));
    const netPaise = (paiseToBigInt(receivablePaise) - paiseToBigInt(payablePaise)).toString();
    return {
      receivablePaise,
      receivableLedgerCount: receivable.length,
      payablePaise,
      payableLedgerCount: payable.length,
      netPaise,
      ledgerCount: ledgers.length,
      unclassifiedLedgerCount: ledgers.length - receivable.length - payable.length,
    };
  } catch {
    return null;
  }
}

export type DashboardSide = "receivable" | "payable" | "net";

export type DashboardSideMetric =
  | { status: "loading" }
  | { status: "unavailable"; message: string }
  | { status: "ready"; paise: string; caption: string; reason: "amount" | "none-configured" | "no-ledgers" };

const CALCULATION_UNAVAILABLE = "Could not calculate balances.";

export function dashboardSideMetric(input: {
  load: "loading" | "error" | "ready";
  summary: BalanceSummary | null;
  side: DashboardSide;
  errorMessage?: string;
}): DashboardSideMetric {
  if (input.load === "loading") {
    return { status: "loading" };
  }
  if (input.load === "error") {
    return { status: "unavailable", message: input.errorMessage ?? "Could not load ledger balances." };
  }
  if (!input.summary) {
    return { status: "unavailable", message: CALCULATION_UNAVAILABLE };
  }
  const summary = input.summary;
  if (input.side === "net") {
    if (summary.ledgerCount === 0) {
      return {
        status: "ready",
        paise: "0",
        caption: "No ledgers configured in this scope.",
        reason: "no-ledgers",
      };
    }
    return {
      status: "ready",
      paise: summary.netPaise,
      caption: "Receivable outstanding minus payable outstanding.",
      reason: "amount",
    };
  }
  const count = input.side === "receivable" ? summary.receivableLedgerCount : summary.payableLedgerCount;
  const paise = input.side === "receivable" ? summary.receivablePaise : summary.payablePaise;
  const noun = input.side === "receivable" ? "receivable" : "payable";
  if (summary.ledgerCount === 0) {
    return {
      status: "ready",
      paise: "0",
      caption: "No ledgers configured in this scope.",
      reason: "no-ledgers",
    };
  }
  if (count === 0) {
    return {
      status: "ready",
      paise: "0",
      caption: `No ${noun} ledgers configured in this scope.`,
      reason: "none-configured",
    };
  }
  return {
    status: "ready",
    paise,
    caption: `Current outstanding balance of ${noun} ledgers in this scope.`,
    reason: "amount",
  };
}

export function unclassifiedPurposeNotice(count: number): string | null {
  if (count <= 0) {
    return null;
  }
  const noun = count === 1 ? "ledger has" : "ledgers have";
  return `${count} ${noun} no receivable or payable purpose recorded. Their balances are left out of these totals until an administrator reviews the classification. They are not treated as payable.`;
}

export type DateRange = { from: string; to: string };

function parseLocalDate(iso: string): Date {
  const [year, month, day] = iso.split("-").map((part) => Number(part));
  return new Date(year, month - 1, day);
}

function formatLocalDate(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, "0");
  const day = String(date.getDate()).padStart(2, "0");
  return `${year}-${month}-${day}`;
}

function addDays(iso: string, days: number): string {
  const date = parseLocalDate(iso);
  date.setDate(date.getDate() + days);
  return formatLocalDate(date);
}

function addMonths(iso: string, months: number): string {
  const date = parseLocalDate(iso);
  date.setMonth(date.getMonth() + months);
  return formatLocalDate(date);
}

export type DatePreset = "month" | "30d" | "quarter" | "year" | "custom";

export function presetRange(preset: Exclude<DatePreset, "custom">, today: string): DateRange {
  if (preset === "month") {
    return { from: `${today.slice(0, 8)}01`, to: today };
  }
  if (preset === "30d") {
    return { from: addDays(today, -30), to: today };
  }
  if (preset === "quarter") {
    return { from: addMonths(today, -3), to: today };
  }
  return { from: `${today.slice(0, 4)}-01-01`, to: today };
}

export function detectPreset(from: string, to: string, today: string): DatePreset {
  const presets: Array<Exclude<DatePreset, "custom">> = ["month", "30d", "quarter", "year"];
  for (const preset of presets) {
    const range = presetRange(preset, today);
    if (range.from === from && range.to === to) {
      return preset;
    }
  }
  return "custom";
}

/** Inclusive range of the same length, ending the day before `from`. */
export function previousPeriod(from: string, to: string): DateRange | null {
  const start = parseLocalDate(from);
  const end = parseLocalDate(to);
  if (Number.isNaN(start.getTime()) || Number.isNaN(end.getTime()) || start > end) {
    return null;
  }
  const days = Math.round((end.getTime() - start.getTime()) / 86_400_000) + 1;
  const previousEnd = addDays(from, -1);
  const previousStart = addDays(previousEnd, -(days - 1));
  return { from: previousStart, to: previousEnd };
}

export function countChangeLabel(current: number, previous: number): string {
  const delta = current - previous;
  if (delta === 0) {
    return "Same as the previous period";
  }
  if (delta > 0) {
    return `${delta} more than the previous period`;
  }
  return `${Math.abs(delta)} fewer than the previous period`;
}
