import { describe, expect, it } from "vitest";
import {
  LEDGER_PURPOSE_CHOICES,
  initialLedgerPurposeSelection,
  ledgerOptionLabel,
  ledgerPurposeLabel,
  ledgerPurposeTag,
  normalizeLedgerDirection,
} from "./ledger-purpose";

describe("ledger purpose setup", () => {
  it("maps customer and supplier wording to the stored direction values", () => {
    expect(LEDGER_PURPOSE_CHOICES.find((choice) => choice.title === "Customers owe us")?.value).toBe("RECEIVABLE");
    expect(LEDGER_PURPOSE_CHOICES.find((choice) => choice.title === "We owe suppliers")?.value).toBe("PAYABLE");
    expect(LEDGER_PURPOSE_CHOICES.map((choice) => choice.badge)).toEqual(["Receivable", "Payable"]);
  });

  it("starts with no purpose selected", () => {
    expect(initialLedgerPurposeSelection()).toBe("");
    expect(normalizeLedgerDirection(initialLedgerPurposeSelection())).toBeNull();
  });

  it("labels stored directions without treating an unknown value as payable", () => {
    expect(ledgerPurposeLabel("RECEIVABLE")).toBe("Receivable ledger");
    expect(ledgerPurposeLabel("PAYABLE")).toBe("Payable ledger");
    expect(ledgerPurposeLabel(null)).toBe("Purpose not recorded");
    expect(normalizeLedgerDirection("PAYABLE")).toBe("PAYABLE");
    expect(normalizeLedgerDirection("DEBIT")).toBeNull();
  });

  it("tags a ledger option as customer or supplier", () => {
    expect(ledgerPurposeTag("RECEIVABLE")).toBe("Customer");
    expect(ledgerPurposeTag("PAYABLE")).toBe("Supplier");
    expect(ledgerPurposeTag(null)).toBe("Purpose not recorded");
    expect(ledgerOptionLabel("Bhramhari ledger", "RECEIVABLE")).toBe("Bhramhari ledger · Customer");
    expect(ledgerOptionLabel("B2SUPP", "PAYABLE")).toBe("B2SUPP · Supplier");
  });
});
