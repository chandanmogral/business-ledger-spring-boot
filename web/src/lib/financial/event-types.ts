export const RECEIVABLE_EVENTS = ["OPENING", "INVOICE", "RECEIPT", "CREDIT_NOTE"] as const;
export const PAYABLE_EVENTS = ["OPENING", "BILL", "PAYMENT", "DEBIT_NOTE"] as const;

export type EventDirection = "RECEIVABLE" | "PAYABLE";

const EVENT_COPY: Record<string, { label: string; effect: string }> = {
  OPENING: {
    label: "Opening balance",
    effect: "Records the starting outstanding balance",
  },
  INVOICE: {
    label: "Customer invoice",
    effect: "Increases what the customer owes",
  },
  RECEIPT: {
    label: "Customer receipt",
    effect: "Reduces what the customer owes",
  },
  CREDIT_NOTE: {
    label: "Credit note",
    effect: "Reduces the receivable without a cash receipt",
  },
  BILL: {
    label: "Supplier bill",
    effect: "Increases what we owe the supplier",
  },
  PAYMENT: {
    label: "Supplier payment",
    effect: "Reduces what we owe the supplier",
  },
  DEBIT_NOTE: {
    label: "Debit note",
    effect: "Reduces the payable without a cash payment",
  },
};

const GENERATED_LINES =
  "Debit and credit lines are generated from this event. The ledger purpose is not a debit or credit choice.";

export function eventTypesForDirection(direction: EventDirection): readonly string[] {
  return direction === "RECEIVABLE" ? RECEIVABLE_EVENTS : PAYABLE_EVENTS;
}

export function eventChoiceLabel(eventType: string): string {
  return EVENT_COPY[eventType]?.label ?? eventType.replaceAll("_", " ").toLowerCase();
}

const ACTIVITY_LABEL: Record<string, string> = {
  OPENING: "Opening balance",
  INVOICE: "Invoice",
  RECEIPT: "Receipt",
  CREDIT_NOTE: "Credit note",
  BILL: "Supplier bill",
  PAYMENT: "Payment",
  DEBIT_NOTE: "Debit note",
};

export function eventActivityLabel(eventType: string): string {
  return ACTIVITY_LABEL[eventType] ?? eventChoiceLabel(eventType);
}

/** One sentence for the selected activity. Null when the event is not available for that purpose. */
export function eventEffectSentence(eventType: string, direction: EventDirection): string | null {
  if (!eventTypesForDirection(direction).includes(eventType)) {
    return null;
  }
  const adds =
    direction === "RECEIVABLE" ? "Adds to what the customer owes." : "Adds to what you owe the supplier.";
  const reduces =
    direction === "RECEIVABLE" ? "Reduces what the customer owes." : "Reduces what you owe the supplier.";
  if (eventType === "OPENING" || eventType === "INVOICE" || eventType === "BILL") {
    return adds;
  }
  if (eventType === "RECEIPT" || eventType === "CREDIT_NOTE" || eventType === "PAYMENT" || eventType === "DEBIT_NOTE") {
    return reduces;
  }
  return null;
}

export function eventPreviewLabel(eventType: string, direction: EventDirection, paise: string): string {
  const amount = `Amount ${paise} paise.`;
  const copy = EVENT_COPY[eventType];
  if (!copy) {
    return `${amount} ${GENERATED_LINES}`;
  }
  if (eventType === "OPENING") {
    const kind = direction === "RECEIVABLE" ? "receivable ledger" : "payable ledger";
    return `${copy.effect} on this ${kind}. ${amount} ${GENERATED_LINES}`;
  }
  return `${copy.effect}. ${amount} ${GENERATED_LINES}`;
}