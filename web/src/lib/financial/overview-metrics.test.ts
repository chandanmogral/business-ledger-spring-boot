import { describe, expect, it, vi } from "vitest";
import { fetchLedgerList, FINANCIAL_LEDGER_LIST_PATH } from "@/lib/client/financial-fetch";
import {
  countChangeLabel,
  dashboardSideMetric,
  detectPreset,
  presetRange,
  previousPeriod,
  summarizeLedgerBalances,
  unclassifiedPurposeNotice,
} from "./overview-metrics";

describe("summarizeLedgerBalances", () => {
  it("nets receivable outstanding against payable outstanding", () => {
    const summary = summarizeLedgerBalances([
      { direction: "RECEIVABLE", balancePaise: "10000" },
      { direction: "RECEIVABLE", balancePaise: "2500" },
      { direction: "PAYABLE", balancePaise: "4000" },
    ]);
    expect(summary).toEqual({
      receivablePaise: "12500",
      receivableLedgerCount: 2,
      payablePaise: "4000",
      payableLedgerCount: 1,
      netPaise: "8500",
      ledgerCount: 3,
      unclassifiedLedgerCount: 0,
    });
  });

  it("sums exact minor units past the floating-point safe integer range", () => {
    const summary = summarizeLedgerBalances([
      { direction: "RECEIVABLE", balancePaise: "9007199254740993" },
      { direction: "RECEIVABLE", balancePaise: "2" },
      { direction: "PAYABLE", balancePaise: "1" },
    ]);
    expect(summary?.receivablePaise).toBe("9007199254740995");
    expect(summary?.payablePaise).toBe("1");
    expect(summary?.netPaise).toBe("9007199254740994");
  });

  it("keeps a negative primary balance in the side total", () => {
    const summary = summarizeLedgerBalances([
      { direction: "RECEIVABLE", balancePaise: "-500" },
      { direction: "PAYABLE", balancePaise: "500" },
    ]);
    expect(summary?.receivablePaise).toBe("-500");
    expect(summary?.netPaise).toBe("-1000");
  });

  it("returns zero sides when the scope has no ledgers", () => {
    const summary = summarizeLedgerBalances([]);
    expect(summary).toEqual({
      receivablePaise: "0",
      receivableLedgerCount: 0,
      payablePaise: "0",
      payableLedgerCount: 0,
      netPaise: "0",
      ledgerCount: 0,
      unclassifiedLedgerCount: 0,
    });
  });

  it("does not infer payable from a negative receivable balance or a missing purpose", () => {
    const summary = summarizeLedgerBalances([
      { direction: "RECEIVABLE", balancePaise: "-500" },
      { direction: null, balancePaise: "999" },
    ]);
    expect(summary?.receivablePaise).toBe("-500");
    expect(summary?.receivableLedgerCount).toBe(1);
    expect(summary?.payablePaise).toBe("0");
    expect(summary?.payableLedgerCount).toBe(0);
    expect(summary?.unclassifiedLedgerCount).toBe(1);
    expect(summary?.netPaise).toBe("-500");
    expect(unclassifiedPurposeNotice(1)).toBe(
      "1 ledger has no receivable or payable purpose recorded. Their balances are left out of these totals until an administrator reviews the classification. They are not treated as payable.",
    );
  });

  it("returns null for a non-integer balance", () => {
    expect(summarizeLedgerBalances([{ direction: "RECEIVABLE", balancePaise: "12.5" }])).toBeNull();
  });
});

describe("dashboard side states", () => {
  it("keeps loading, an API error, no ledgers, and no payable ledgers distinct", () => {
    expect(dashboardSideMetric({ load: "loading", summary: null, side: "payable" })).toEqual({ status: "loading" });
    expect(
      dashboardSideMetric({
        load: "error",
        summary: null,
        side: "payable",
        errorMessage: "Could not load ledger balances.",
      }),
    ).toEqual({ status: "unavailable", message: "Could not load ledger balances." });
    expect(dashboardSideMetric({ load: "ready", summary: null, side: "payable" })).toEqual({
      status: "unavailable",
      message: "Could not calculate balances.",
    });

    const empty = summarizeLedgerBalances([]);
    expect(dashboardSideMetric({ load: "ready", summary: empty, side: "payable" })).toEqual({
      status: "ready",
      paise: "0",
      caption: "No ledgers configured in this scope.",
      reason: "no-ledgers",
    });
    expect(dashboardSideMetric({ load: "ready", summary: empty, side: "receivable" })).toMatchObject({
      reason: "no-ledgers",
    });

    const receivableOnly = summarizeLedgerBalances([{ direction: "RECEIVABLE", balancePaise: "100" }]);
    expect(dashboardSideMetric({ load: "ready", summary: receivableOnly, side: "payable" })).toEqual({
      status: "ready",
      paise: "0",
      caption: "No payable ledgers configured in this scope.",
      reason: "none-configured",
    });
    expect(dashboardSideMetric({ load: "ready", summary: receivableOnly, side: "receivable" })).toEqual({
      status: "ready",
      paise: "100",
      caption: "Current outstanding balance of receivable ledgers in this scope.",
      reason: "amount",
    });
    expect(dashboardSideMetric({ load: "ready", summary: receivableOnly, side: "net" })).toMatchObject({
      paise: "100",
      caption: "Receivable outstanding minus payable outstanding.",
      reason: "amount",
    });

    const zeroPayable = summarizeLedgerBalances([{ direction: "PAYABLE", balancePaise: "0" }]);
    expect(dashboardSideMetric({ load: "ready", summary: zeroPayable, side: "payable" })).toMatchObject({
      paise: "0",
      reason: "amount",
      caption: "Current outstanding balance of payable ledgers in this scope.",
    });
  });

  it("requests dashboard totals and the ledger list from the same scoped ledger balances URL", async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify([]), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    const scope = { organizationId: "org-1", businessIds: ["biz-a", "biz-b"] };
    await fetchLedgerList(scope);
    expect(fetchMock).toHaveBeenCalledWith(
      `${FINANCIAL_LEDGER_LIST_PATH}?org=org-1&business=biz-a%2Cbiz-b`,
      expect.objectContaining({ method: "GET", credentials: "same-origin", cache: "no-store" }),
    );
    vi.unstubAllGlobals();
  });
});

describe("date presets and comparison periods", () => {
  const today = "2026-12-08";

  it("builds the current month through today", () => {
    expect(presetRange("month", today)).toEqual({ from: "2026-12-01", to: today });
    expect(detectPreset("2026-12-01", today, today)).toBe("month");
  });

  it("builds a 30-day lookback and the matching previous window", () => {
    expect(presetRange("30d", today)).toEqual({ from: "2026-11-08", to: today });
    expect(previousPeriod("2026-11-08", "2026-12-08")).toEqual({ from: "2026-10-08", to: "2026-11-07" });
  });

  it("builds the calendar year and a three-month lookback", () => {
    expect(presetRange("year", today)).toEqual({ from: "2026-01-01", to: today });
    expect(presetRange("quarter", today)).toEqual({ from: "2026-09-08", to: today });
    expect(detectPreset("2026-01-01", "2026-12-01", today)).toBe("custom");
  });

  it("describes count movement without calling an increase good", () => {
    expect(countChangeLabel(10, 8)).toBe("2 more than the previous period");
    expect(countChangeLabel(8, 10)).toBe("2 fewer than the previous period");
    expect(countChangeLabel(4, 4)).toBe("Same as the previous period");
  });
});
