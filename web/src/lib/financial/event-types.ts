export const RECEIVABLE_EVENTS = ["OPENING", "INVOICE", "RECEIPT", "CREDIT_NOTE"] as const;
export const PAYABLE_EVENTS = ["OPENING", "BILL", "PAYMENT", "DEBIT_NOTE"] as const;

export type EventDirection = "RECEIVABLE" | "PAYABLE";

export function eventTypesForDirection(direction: EventDirection): readonly string[] {
  return direction === "RECEIVABLE" ? RECEIVABLE_EVENTS : PAYABLE_EVENTS;
}

export function eventPreviewLabel(eventType: string, direction: EventDirection, paise: string): string {
  const inrHint = `amount ${paise} paise`;
  if (eventType === "OPENING") {
    return `Record an opening balance (${inrHint}) on this ${direction === "RECEIVABLE" ? "receivable" : "payable"} ledger.`;
  }
  return `Post a ${eventType.replaceAll("_", " ").toLowerCase()} event (${inrHint}) on this ledger. The server generates balanced journal lines.`;
}