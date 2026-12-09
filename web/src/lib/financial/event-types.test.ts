import { describe, expect, it } from "vitest";
import {
  PAYABLE_EVENTS,
  RECEIVABLE_EVENTS,
  eventActivityLabel,
  eventEffectSentence,
  eventPreviewLabel,
  eventTypesForDirection,
} from "./event-types";

describe("eventTypesForDirection", () => {
  it("omits transfer event types from posting choices", () => {
    const receivable = eventTypesForDirection("RECEIVABLE");
    const payable = eventTypesForDirection("PAYABLE");
    expect(receivable).toEqual(RECEIVABLE_EVENTS);
    expect(payable).toEqual(PAYABLE_EVENTS);
    for (const list of [receivable, payable]) {
      expect(list).not.toContain("TRANSFER_IN");
      expect(list).not.toContain("TRANSFER_OUT");
    }
  });

  it("describes the event operation and generated journal lines", () => {
    const invoice = eventPreviewLabel("INVOICE", "RECEIVABLE", "1500");
    expect(invoice).toContain("Increases what the customer owes");
    expect(invoice).toContain("Amount 1500 paise");
    expect(invoice).toContain("Debit and credit lines are generated from this event");
    expect(invoice).toContain("The ledger purpose is not a debit or credit choice");

    const bill = eventPreviewLabel("BILL", "PAYABLE", "800");
    expect(bill).toContain("Increases what we owe the supplier");
    expect(eventPreviewLabel("OPENING", "PAYABLE", "100")).toContain("payable ledger");
    expect(eventPreviewLabel("OPENING", "RECEIVABLE", "100")).toContain("receivable ledger");
  });

  it("uses a short activity label and one effect sentence for the selected purpose", () => {
    expect(eventTypesForDirection("RECEIVABLE").map(eventActivityLabel)).toEqual([
      "Opening balance",
      "Invoice",
      "Receipt",
      "Credit note",
    ]);
    expect(eventTypesForDirection("PAYABLE").map(eventActivityLabel)).toEqual([
      "Opening balance",
      "Supplier bill",
      "Payment",
      "Debit note",
    ]);
    expect(eventEffectSentence("INVOICE", "RECEIVABLE")).toBe("Adds to what the customer owes.");
    expect(eventEffectSentence("RECEIPT", "RECEIVABLE")).toBe("Reduces what the customer owes.");
    expect(eventEffectSentence("BILL", "PAYABLE")).toBe("Adds to what you owe the supplier.");
    expect(eventEffectSentence("PAYMENT", "PAYABLE")).toBe("Reduces what you owe the supplier.");
    expect(eventEffectSentence("BILL", "RECEIVABLE")).toBeNull();
    expect(eventEffectSentence("INVOICE", "PAYABLE")).toBeNull();
  });
});