export type LedgerDirection = "RECEIVABLE" | "PAYABLE";

export const UNSELECTED_LEDGER_PURPOSE = "" as const;

export type LedgerPurposeSelection = LedgerDirection | typeof UNSELECTED_LEDGER_PURPOSE;

export type LedgerPurposeChoice = {
  value: LedgerDirection;
  title: string;
  badge: string;
  example: string;
};

/** Setup choices. API values stay RECEIVABLE and PAYABLE. Nothing is preselected. */
export const LEDGER_PURPOSE_CHOICES: readonly LedgerPurposeChoice[] = [
  {
    value: "RECEIVABLE",
    title: "Customers owe us",
    badge: "Receivable",
    example: "A customer invoice increases what the customer owes; recording a receipt reduces it.",
  },
  {
    value: "PAYABLE",
    title: "We owe suppliers",
    badge: "Payable",
    example: "A supplier bill increases what we owe; recording a payment reduces it.",
  },
];

export const LEDGER_PURPOSE_EXPLANATION =
  "This classification groups the ledger on outstanding receivable and payable summaries. It does not ask you to choose debit or credit for each transaction. The event you post later determines the journal lines.";

export function initialLedgerPurposeSelection(): LedgerPurposeSelection {
  return UNSELECTED_LEDGER_PURPOSE;
}

export function normalizeLedgerDirection(value: unknown): LedgerDirection | null {
  return value === "RECEIVABLE" || value === "PAYABLE" ? value : null;
}

export function ledgerPurposeLabel(direction: LedgerDirection | null): string {
  if (direction === "RECEIVABLE") return "Receivable ledger";
  if (direction === "PAYABLE") return "Payable ledger";
  return "Purpose not recorded";
}

/** Short tag for a ledger picker. Customer and supplier match the ledger purpose. */
export function ledgerPurposeTag(direction: LedgerDirection | null): string {
  if (direction === "RECEIVABLE") return "Customer";
  if (direction === "PAYABLE") return "Supplier";
  return "Purpose not recorded";
}

export function ledgerOptionLabel(displayName: string, direction: LedgerDirection | null): string {
  return `${displayName} · ${ledgerPurposeTag(direction)}`;
}

export function ledgerPurposeDetail(direction: LedgerDirection | null): { label: string; explanation: string } {
  if (direction === "RECEIVABLE") {
    return {
      label: "Receivable ledger",
      explanation:
        "Tracks money customers owe the organization. Invoice, receipt, and credit-note events generate the debit and credit lines.",
    };
  }
  if (direction === "PAYABLE") {
    return {
      label: "Payable ledger",
      explanation:
        "Tracks money the organization owes suppliers. Bill, payment, and debit-note events generate the debit and credit lines.",
    };
  }
  return {
    label: "Purpose not recorded",
    explanation:
      "This ledger has no receivable or payable classification, so its balance is left out of those dashboard totals.",
  };
}
