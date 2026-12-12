import { describe, expect, it } from "vitest";
import { compactInr, flowSeries, granularityFor, niceCeil, percentOf } from "./flow-series";

const directions = new Map<string, "RECEIVABLE" | "PAYABLE" | null>([
  ["r", "RECEIVABLE"],
  ["p", "PAYABLE"],
  ["u", null],
]);

function entry(ledgerId: string, entryDate: string, entryEvent: string, amountPaise: string, extra: Partial<{ reversesEntryId: string; reversedByEntryId: string }> = {}) {
  return {
    ledgerId,
    entryDate,
    entryEvent,
    amountPaise,
    reversesEntryId: extra.reversesEntryId ?? null,
    reversedByEntryId: extra.reversedByEntryId ?? null,
  };
}

describe("granularityFor", () => {
  it("picks day, week or month by range length", () => {
    expect(granularityFor("2026-12-01", "2026-12-12")).toBe("day");
    expect(granularityFor("2026-09-12", "2026-12-12")).toBe("week");
    expect(granularityFor("2026-01-01", "2026-12-12")).toBe("month");
  });
});

describe("flowSeries", () => {
  it("fills every day and splits money in and out by ledger purpose", () => {
    const series = flowSeries(
      [
        entry("r", "2026-12-02", "INVOICE", "100000"),
        entry("r", "2026-12-03", "RECEIPT", "40000"),
        entry("p", "2026-12-03", "BILL", "50000"),
        entry("p", "2026-12-05", "PAYMENT", "20000"),
        entry("p", "2026-12-05", "OPENING", "999999"),
        entry("r", "2026-12-05", "RECEIPT", "7000", { reversedByEntryId: "x" }),
        entry("r", "2026-12-05", "CREDIT_NOTE", "1000"),
        entry("u", "2026-12-05", "RECEIPT", "5000"),
      ],
      directions,
      "2026-12-01",
      "2026-12-05",
    );
    expect(series.granularity).toBe("day");
    expect(series.buckets.map((b) => b.key)).toEqual(["2026-12-01", "2026-12-02", "2026-12-03", "2026-12-04", "2026-12-05"]);
    expect(series.totals.invoiced).toBe(BigInt(100000));
    expect(series.totals.collected).toBe(BigInt(40000));
    expect(series.totals.billed).toBe(BigInt(50000));
    expect(series.totals.paid).toBe(BigInt(20000));
    expect(series.totals.adjustments).toBe(1);
    expect(series.buckets[2].collected).toBe(BigInt(40000));
    expect(series.buckets[2].billed).toBe(BigInt(50000));
    expect(series.buckets[4].paid).toBe(BigInt(20000));
  });

  it("groups by Monday-start weeks for longer ranges", () => {
    const series = flowSeries([entry("r", "2026-12-06", "RECEIPT", "100")], directions, "2026-09-12", "2026-12-12");
    expect(series.granularity).toBe("week");
    const week = series.buckets.find((b) => b.key === "2026-11-30");
    expect(week?.collected).toBe(BigInt(100));
  });
});

describe("formatting helpers", () => {
  it("formats compact Indian amounts", () => {
    expect(compactInr(950)).toBe("₹950");
    expect(compactInr(12000)).toBe("₹12k");
    expect(compactInr(150000)).toBe("₹1.5L");
    expect(compactInr(-23000000)).toBe("−₹2.3Cr");
  });

  it("rounds axis maxima to nice steps", () => {
    expect(niceCeil(0)).toBe(0);
    expect(niceCeil(13)).toBe(20);
    expect(niceCeil(2300)).toBe(2500);
    expect(niceCeil(41000)).toBe(50000);
  });

  it("computes a percentage with one decimal", () => {
    expect(percentOf(BigInt(1), BigInt(3))).toBe(33.3);
    expect(percentOf(BigInt(1), BigInt(0))).toBeNull();
  });
});
