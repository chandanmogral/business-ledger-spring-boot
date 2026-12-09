import { normalizeLedgerDirection, ledgerPurposeTag } from "./ledger-purpose";
import { paiseToBigInt, sumPaise } from "../money";

/** Overview balance row. Purpose is not on this payload; it is joined from the ledger list. */
export type ReportOverviewLedger = {
  ledgerId: string;
  displayName: string;
  businessId: string;
  balancePaise: string;
};

/** Ledger-list record used only to identify purpose and confirm the same ledger. */
export type ReportPurposeLedger = {
  id: string;
  businessId: string;
  direction: unknown;
};

export type ReportPurposeState = "RECEIVABLE" | "PAYABLE" | "unrecorded" | "unmatched";

export type ReportBalanceRow = {
  ledgerId: string;
  displayName: string;
  businessId: string;
  /** Null when the overview amount is not an exact integer minor-unit value. */
  balancePaise: string | null;
  purpose: ReportPurposeState;
};

export type ReportBalanceTotals = {
  receivablePaise: string;
  payablePaise: string;
  netPaise: string;
  ledgerCount: number;
  businessCount: number;
  unclassifiedLedgerCount: number;
};

export type ReportBalanceJoin = {
  rows: ReportBalanceRow[];
  /** Null when balances and purposes cannot be matched without guessing. */
  totals: ReportBalanceTotals | null;
};

export const REPORT_ACCESS_DENIED = "You do not have access to reports in this scope.";
export const REPORT_LOAD_ERROR = "Could not load reports.";
export const REPORT_EMPTY_SCOPE = "No businesses are in this organization yet.";
export const REPORT_UNMATCHED =
  "Summary totals are unavailable because each balance could not be matched to one ledger purpose.";
export const REPORT_PURPOSE_DENIED =
  "Ledger purposes are not available for this access, so summary totals are not shown.";
export const REPORT_PURPOSE_ERROR = "Summary totals are unavailable because ledger purposes could not be loaded.";

export type ReportFetchPhase = "loading" | "denied" | "error" | "ready";

export type ReportOverviewModel =
  | { kind: "loading" }
  | { kind: "access-denied"; message: string }
  | { kind: "empty-scope"; message: string }
  | { kind: "api-error"; message: string }
  | { kind: "unavailable"; message: string; rows: ReportBalanceRow[] }
  | {
      kind: "ready";
      rows: ReportBalanceRow[];
      totals: ReportBalanceTotals;
      unclassifiedNotice: string | null;
    };

function exactPaise(value: string): string | null {
  try {
    return paiseToBigInt(value).toString();
  } catch {
    return null;
  }
}

function unmatchedRow(row: ReportOverviewLedger): ReportBalanceRow {
  return {
    ledgerId: row.ledgerId,
    displayName: row.displayName,
    businessId: row.businessId,
    balancePaise: exactPaise(row.balancePaise),
    purpose: "unmatched",
  };
}

/**
 * Joins overview balances to the ledger list by ledger id.
 * Totals use overview minor units only. A missing, duplicate, or conflicting match
 * leaves totals null instead of guessing a purpose or a zero.
 */
export function joinReportBalances(
  overviewLedgers: ReportOverviewLedger[],
  purposeLedgers: ReportPurposeLedger[],
): ReportBalanceJoin {
  const overviewIds = new Set<string>();
  let overviewDuplicate = false;
  for (const row of overviewLedgers) {
    if (!row.ledgerId || overviewIds.has(row.ledgerId)) {
      overviewDuplicate = true;
      continue;
    }
    overviewIds.add(row.ledgerId);
  }

  const purposeById = new Map<string, ReportPurposeLedger>();
  let purposeDuplicate = false;
  for (const ledger of purposeLedgers) {
    if (!ledger.id || purposeById.has(ledger.id)) {
      purposeDuplicate = true;
      continue;
    }
    purposeById.set(ledger.id, ledger);
  }

  const sameLedgerSet =
    !overviewDuplicate &&
    !purposeDuplicate &&
    overviewIds.size === purposeById.size &&
    [...overviewIds].every((id) => purposeById.has(id));

  if (overviewDuplicate || purposeDuplicate) {
    return { rows: overviewLedgers.map(unmatchedRow), totals: null };
  }

  let matchFailed = !sameLedgerSet;
  const rows = overviewLedgers.map((row) => {
    const purpose = purposeById.get(row.ledgerId);
    const balancePaise = exactPaise(row.balancePaise);
    if (!purpose || purpose.businessId !== row.businessId || balancePaise == null) {
      matchFailed = true;
      return unmatchedRow(row);
    }
    const direction = normalizeLedgerDirection(purpose.direction);
    return {
      ledgerId: row.ledgerId,
      displayName: row.displayName,
      businessId: row.businessId,
      balancePaise,
      purpose: direction ?? "unrecorded",
    } satisfies ReportBalanceRow;
  });

  if (matchFailed) {
    return { rows, totals: null };
  }

  const classified = rows.filter((row) => row.purpose === "RECEIVABLE" || row.purpose === "PAYABLE");
  const unrecorded = rows.filter((row) => row.purpose === "unrecorded");
  try {
    const receivablePaise = sumPaise(
      classified.filter((row) => row.purpose === "RECEIVABLE").map((row) => row.balancePaise ?? "0"),
    );
    const payablePaise = sumPaise(
      classified.filter((row) => row.purpose === "PAYABLE").map((row) => row.balancePaise ?? "0"),
    );
    const netPaise = (paiseToBigInt(receivablePaise) - paiseToBigInt(payablePaise)).toString();
    return {
      rows,
      totals: {
        receivablePaise,
        payablePaise,
        netPaise,
        ledgerCount: rows.length,
        businessCount: new Set(rows.map((row) => row.businessId)).size,
        unclassifiedLedgerCount: unrecorded.length,
      },
    };
  } catch {
    return { rows, totals: null };
  }
}

export function reportPurposeLabel(purpose: ReportPurposeState): string {
  if (purpose === "RECEIVABLE" || purpose === "PAYABLE") {
    return ledgerPurposeTag(purpose);
  }
  if (purpose === "unrecorded") {
    return "Purpose not recorded";
  }
  return "Purpose unavailable";
}

export function ledgersAcrossBusinessesCaption(businessCount: number): string {
  const noun = businessCount === 1 ? "business" : "businesses";
  return `Across ${businessCount} ${noun}`;
}

export function reportUnclassifiedNotice(count: number): string | null {
  if (count <= 0) {
    return null;
  }
  const noun = count === 1 ? "ledger has" : "ledgers have";
  return `${count} ${noun} no purpose recorded. Those balances are left out of receivable and payable, and are not treated as payable.`;
}

export function presentReportOverview(input: {
  organizationBusinessCount: number | null;
  overview: ReportFetchPhase;
  purposes: ReportFetchPhase;
  overviewLedgers: ReportOverviewLedger[] | null;
  purposeLedgers: ReportPurposeLedger[] | null;
}): ReportOverviewModel {
  if (input.overview === "denied") {
    return { kind: "access-denied", message: REPORT_ACCESS_DENIED };
  }
  if (input.organizationBusinessCount === 0) {
    return { kind: "empty-scope", message: REPORT_EMPTY_SCOPE };
  }
  if (input.overview === "loading" || input.purposes === "loading") {
    return { kind: "loading" };
  }
  if (input.overview === "error" || !input.overviewLedgers) {
    return { kind: "api-error", message: REPORT_LOAD_ERROR };
  }
  if (input.purposes === "denied") {
    return {
      kind: "unavailable",
      message: REPORT_PURPOSE_DENIED,
      rows: input.overviewLedgers.map(unmatchedRow),
    };
  }
  if (input.purposes === "error" || !input.purposeLedgers) {
    return {
      kind: "unavailable",
      message: REPORT_PURPOSE_ERROR,
      rows: input.overviewLedgers.map(unmatchedRow),
    };
  }
  const joined = joinReportBalances(input.overviewLedgers, input.purposeLedgers);
  if (!joined.totals) {
    return { kind: "unavailable", message: REPORT_UNMATCHED, rows: joined.rows };
  }
  return {
    kind: "ready",
    rows: joined.rows,
    totals: joined.totals,
    unclassifiedNotice: reportUnclassifiedNotice(joined.totals.unclassifiedLedgerCount),
  };
}
