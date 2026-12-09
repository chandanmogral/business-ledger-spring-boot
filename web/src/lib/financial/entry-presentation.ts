export type EntryTone = "debit" | "credit" | "neutral";

export type EntryTypePresentation = {
  label: string;
  tone: EntryTone;
};

/**
 * Primary-account side for a normal (non-reversal) posted event.
 * Mirrors LedgerEventPostingRules. Reversals swap the lines but keep the original event name,
 * so they are not classified as debit or credit from the event alone.
 */
const PRIMARY_SIDE: Record<"RECEIVABLE" | "PAYABLE", Record<string, "debit" | "credit">> = {
  RECEIVABLE: {
    OPENING: "debit",
    INVOICE: "debit",
    RECEIPT: "credit",
    CREDIT_NOTE: "credit",
    TRANSFER_OUT: "credit",
    TRANSFER_IN: "debit",
  },
  PAYABLE: {
    OPENING: "credit",
    BILL: "credit",
    PAYMENT: "debit",
    DEBIT_NOTE: "debit",
    TRANSFER_OUT: "debit",
    TRANSFER_IN: "credit",
  },
};

export function titleCaseEvent(event: string): string {
  const words = event.trim().toLowerCase().split("_").filter(Boolean);
  if (words.length === 0) {
    return "Entry";
  }
  return words.map((word) => word.charAt(0).toUpperCase() + word.slice(1)).join(" ");
}

export function entryTypePresentation(
  entryEvent: string,
  direction: "RECEIVABLE" | "PAYABLE" | null,
  reversesEntryId: string | null,
): EntryTypePresentation {
  if (reversesEntryId) {
    return { label: `Reversal · ${titleCaseEvent(entryEvent)}`, tone: "neutral" };
  }
  const side = direction ? PRIMARY_SIDE[direction][entryEvent] : undefined;
  const eventLabel = titleCaseEvent(entryEvent);
  if (!side) {
    return { label: eventLabel, tone: "neutral" };
  }
  return { label: `${side === "debit" ? "Debit" : "Credit"} · ${eventLabel}`, tone: side };
}
