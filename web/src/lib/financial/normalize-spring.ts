import { normalizeLedgerDirection } from "./ledger-purpose";
import { paiseToJsonString } from "../money";
import type {
  ActivityResponse,
  EntrySearchResponse,
  LedgerEntryDetail,
  LedgerHistoryEntry,
  LedgerHistoryResponse,
  LedgerSummary,
  OverviewResponse,
} from "./types";

type SpringLedgerSummary = {
  id: string;
  displayName: string;
  businessLabel: string;
  businessId: string;
  direction: unknown;
  balancePaise: string | number;
  offsetAccountsUsePrimary?: boolean;
  capabilities?: string[];
};

export function normalizeLedgerSummary(row: SpringLedgerSummary): LedgerSummary {
  return {
    id: row.id,
    displayName: row.displayName,
    businessLabel: row.businessLabel,
    businessId: row.businessId,
    direction: normalizeLedgerDirection(row.direction),
    balancePaise: paiseToJsonString(row.balancePaise),
    offsetAccountsUsePrimary: row.offsetAccountsUsePrimary === true,
    capabilities: row.capabilities ?? [],
  };
}

type SpringOverview = {
  totalBalancePaise: string | number;
  ledgers: Array<{
    ledgerId: string;
    displayName: string;
    businessId: string;
    balancePaise: string | number;
  }>;
};

export function normalizeOverview(payload: SpringOverview): OverviewResponse {
  return {
    totalBalancePaise: paiseToJsonString(payload.totalBalancePaise),
    ledgers: payload.ledgers.map((row) => ({
      ledgerId: row.ledgerId,
      displayName: row.displayName,
      businessId: row.businessId,
      balancePaise: paiseToJsonString(row.balancePaise),
    })),
  };
}

function normalizeHistoryEntry(entry: {
  id: string;
  entryDate: string;
  description: string;
  reference: string | null;
  entryEvent: string;
  amountPaise: string | number | null;
  transferId?: string | null;
  reversesEntryId?: string | null;
  reversedByEntryId?: string | null;
}): LedgerHistoryEntry {
  return {
    id: entry.id,
    entryDate: entry.entryDate,
    description: entry.description,
    reference: entry.reference,
    entryEvent: entry.entryEvent,
    amountPaise: entry.amountPaise == null ? null : paiseToJsonString(entry.amountPaise),
    transferId: entry.transferId ?? null,
    reversesEntryId: entry.reversesEntryId ?? null,
    reversedByEntryId: entry.reversedByEntryId ?? null,
  };
}

export function normalizeHistory(payload: {
  page: number;
  size: number;
  entries: Array<Parameters<typeof normalizeHistoryEntry>[0]>;
}): LedgerHistoryResponse {
  return {
    page: payload.page,
    size: payload.size,
    entries: payload.entries.map(normalizeHistoryEntry),
  };
}

export function normalizeEntryDetail(payload: {
  id: string;
  entryDate: string;
  description: string;
  reference: string | null;
  entryEvent: string;
  amountPaise: string | number | null;
  transferId?: string | null;
  reversesEntryId?: string | null;
  reversedByEntryId?: string | null;
  lines: Array<{
    lineNumber: number;
    accountId: string;
    accountCode?: string | null;
    accountName?: string | null;
    debitPaise: string | number;
    creditPaise: string | number;
  }>;
}): LedgerEntryDetail {
  return {
    ...normalizeHistoryEntry(payload),
    transferId: payload.transferId ?? null,
    reversesEntryId: payload.reversesEntryId ?? null,
    reversedByEntryId: payload.reversedByEntryId ?? null,
    lines: payload.lines.map((line) => ({
      lineNumber: line.lineNumber,
      accountId: line.accountId,
      accountCode: line.accountCode ?? null,
      accountName: line.accountName ?? null,
      debitPaise: paiseToJsonString(line.debitPaise),
      creditPaise: paiseToJsonString(line.creditPaise),
    })),
  };
}

export function normalizeEntrySearch(payload: {
  entries: Array<{
    entryId: string;
    ledgerId: string;
    entryDate: string;
    entryEvent: string;
    reference: string | null;
    description: string;
    amountPaise: string | number | null;
    transferId: string | null;
    reversesEntryId: string | null;
    reversedByEntryId: string | null;
  }>;
  page: number;
  size: number;
  totalCount: number;
}): EntrySearchResponse {
  return {
    page: payload.page,
    size: payload.size,
    totalCount: payload.totalCount,
    entries: payload.entries.map((row) => ({
      entryId: row.entryId,
      ledgerId: row.ledgerId,
      entryDate: row.entryDate,
      entryEvent: row.entryEvent,
      reference: row.reference,
      description: row.description,
      amountPaise: row.amountPaise == null ? null : paiseToJsonString(row.amountPaise),
      transferId: row.transferId,
      reversesEntryId: row.reversesEntryId,
      reversedByEntryId: row.reversedByEntryId,
    })),
  };
}

export function normalizeTransfer(payload: {
  id: string;
  sourceLedgerId: string;
  destinationLedgerId: string;
  amountPaise: string | number;
  outbound: Parameters<typeof normalizeEntryDetail>[0];
  inbound: Parameters<typeof normalizeEntryDetail>[0];
}) {
  return {
    transferId: payload.id,
    sourceLedgerId: payload.sourceLedgerId,
    destinationLedgerId: payload.destinationLedgerId,
    amountPaise: paiseToJsonString(payload.amountPaise),
    outbound: normalizeEntryDetail(payload.outbound),
    inbound: normalizeEntryDetail(payload.inbound),
  };
}

export function normalizeActivity(payload: {
  fromDate: string;
  toDate: string;
  netPrimaryPaiseMovement: string | number;
  entryCount: number;
}): ActivityResponse {
  return {
    fromDate: payload.fromDate,
    toDate: payload.toDate,
    entryCount: payload.entryCount,
    netPrimaryPaiseMovement: paiseToJsonString(payload.netPrimaryPaiseMovement),
  };
}