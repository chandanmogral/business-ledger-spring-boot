import { describe, expect, it } from "vitest";
import { entryTypePresentation } from "./entry-presentation";

describe("entryTypePresentation", () => {
  it("labels the primary-account side for receivable and payable events", () => {
    expect(entryTypePresentation("INVOICE", "RECEIVABLE", null)).toEqual({
      label: "Debit · Invoice",
      tone: "debit",
    });
    expect(entryTypePresentation("RECEIPT", "RECEIVABLE", null)).toEqual({
      label: "Credit · Receipt",
      tone: "credit",
    });
    expect(entryTypePresentation("BILL", "PAYABLE", null)).toEqual({
      label: "Credit · Bill",
      tone: "credit",
    });
    expect(entryTypePresentation("PAYMENT", "PAYABLE", null)).toEqual({
      label: "Debit · Payment",
      tone: "debit",
    });
  });

  it("does not guess a side for reversals", () => {
    expect(entryTypePresentation("INVOICE", "RECEIVABLE", "entry-1")).toEqual({
      label: "Reversal · Invoice",
      tone: "neutral",
    });
  });

  it("keeps an unknown event as text without a debit or credit tone", () => {
    expect(entryTypePresentation("ADJUSTMENT", null, null)).toEqual({
      label: "Adjustment",
      tone: "neutral",
    });
  });
});
