export type PaiseString = string;

export type LedgerSummary = {
  id: string;
  displayName: string;
  businessLabel: string;
  businessId: string;
  direction: "RECEIVABLE" | "PAYABLE" | null;
  balancePaise: PaiseString;
  offsetAccountsUsePrimary: boolean;
  capabilities: string[];
};

export type OverviewResponse = {
  totalBalancePaise: PaiseString;
  ledgers: Array<{
    ledgerId: string;
    displayName: string;
    businessId: string;
    balancePaise: PaiseString;
  }>;
};

export type LedgerHistoryEntry = {
  id: string;
  entryDate: string;
  description: string;
  reference: string | null;
  entryEvent: string;
  amountPaise: PaiseString | null;
  transferId: string | null;
  reversesEntryId: string | null;
  reversedByEntryId: string | null;
};

export type LedgerHistoryResponse = {
  page: number;
  size: number;
  entries: LedgerHistoryEntry[];
};

export type LedgerEntryDetail = LedgerHistoryEntry & {
  transferId: string | null;
  reversesEntryId: string | null;
  reversedByEntryId: string | null;
  lines: Array<{
    lineNumber: number;
    accountId: string;
    accountCode: string | null;
    accountName: string | null;
    debitPaise: PaiseString;
    creditPaise: PaiseString;
  }>;
};

export type EntrySearchRow = {
  entryId: string;
  ledgerId: string;
  entryDate: string;
  entryEvent: string;
  reference: string | null;
  description: string;
  amountPaise: PaiseString | null;
  transferId: string | null;
  reversesEntryId: string | null;
  reversedByEntryId: string | null;
};

export type EntrySearchResponse = {
  entries: EntrySearchRow[];
  page: number;
  size: number;
  totalCount: number;
};

export type ActivityResponse = {
  fromDate: string;
  toDate: string;
  netPrimaryPaiseMovement: PaiseString;
  entryCount: number;
};

export type DateSemanticsResponse = {
  organizationTimezone: string;
  entryDateFieldMeaning: string;
};