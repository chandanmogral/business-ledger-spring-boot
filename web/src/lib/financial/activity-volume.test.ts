import { describe, expect, it } from "vitest";
import { barHeightPercent, monthlyPostedVolume } from "./activity-volume";

const directions = new Map<string, "RECEIVABLE" | "PAYABLE" | null>([
  ["ar", "RECEIVABLE"],
  ["ap", "PAYABLE"],
]);

describe("monthlyPostedVolume", () => {
  it("groups posted amounts by month and ledger purpose, excluding openings and reversals", () => {
    const months = monthlyPostedVolume(
      [
        entry("ar", "2026-12-08", "OPENING", "1000000"),
        entry("ar", "2026-12-08", "INVOICE", "1000000"),
        entry("ar", "2026-12-08", "RECEIPT", "500000"),
        entry("ap", "2026-12-09", "BILL", "1000000"),
        entry("ap", "2026-12-09", "PAYMENT", "100000"),
        { ...entry("ar", "2026-11-02", "INVOICE", "200000"), reversesEntryId: "original" },
        { ...entry("ar", "2026-11-01", "INVOICE", "200000"), reversedByEntryId: "reversal" },
      ],
      directions,
    );
    expect(months).toEqual([
      { month: "2026-12", label: "Dec 2026", receivablePaise: "1500000", payablePaise: "1100000" },
    ]);
  });

  it("keeps exact paise when measuring bar height", () => {
    expect(barHeightPercent("1500000", "1500000")).toBe(100);
    expect(barHeightPercent("0", "1500000")).toBe(0);
    expect(barHeightPercent("9007199254740993", "9007199254740993")).toBe(100);
  });
});

function entry(ledgerId: string, entryDate: string, entryEvent: string, amountPaise: string) {
  return {
    ledgerId,
    entryDate,
    entryEvent,
    amountPaise,
    reversesEntryId: null,
    reversedByEntryId: null,
  };
}
