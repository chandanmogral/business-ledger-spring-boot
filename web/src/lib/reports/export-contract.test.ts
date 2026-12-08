import { describe, expect, it } from "vitest";
import { exportPollShouldContinue, nextExportPollDelayMs, parseExportCreateBody } from "./export-contract";

describe("report export contract", () => {
  it("rejects PDF and unknown parameters before a job is described", () => {
    expect(parseExportCreateBody({ format: "PDF", reportType: "OVERVIEW", parameters: {} }).ok).toBe(false);
    expect(
      parseExportCreateBody({
        format: "CSV",
        reportType: "OVERVIEW",
        parameters: { businessId: "22222222-2222-4222-8222-222222222222" },
      }).ok,
    ).toBe(false);
  });

  it("accepts a ledger activity CSV with inclusive dates", () => {
    const parsed = parseExportCreateBody({
      format: "CSV",
      reportType: "LEDGER_ACTIVITY",
      parameters: {
        fromDate: "2026-01-01",
        toDate: "2026-01-31",
        ledgerId: "22222222-2222-4222-8222-222222222222",
      },
    });
    expect(parsed.ok).toBe(true);
  });

  it("stops polling on terminal export states and backs off while pending", () => {
    expect(exportPollShouldContinue("PENDING")).toBe(true);
    expect(exportPollShouldContinue("PROCESSING")).toBe(true);
    expect(exportPollShouldContinue("COMPLETED")).toBe(false);
    expect(exportPollShouldContinue("FAILED")).toBe(false);
    expect(exportPollShouldContinue("EXPIRED")).toBe(false);
    expect(nextExportPollDelayMs(2000)).toBe(3000);
    expect(nextExportPollDelayMs(8000)).toBe(8000);
  });

  it("accepts a sorted business scope and still rejects a singular business id", () => {
    const parsed = parseExportCreateBody({
      format: "CSV",
      reportType: "OVERVIEW",
      parameters: {
        businessIds: ["33333333-3333-4333-8333-333333333333", "22222222-2222-4222-8222-222222222222"],
      },
    });
    expect(parsed.ok).toBe(true);
    if (parsed.ok) {
      expect(parsed.body.parameters.businessIds).toEqual([
        "22222222-2222-4222-8222-222222222222",
        "33333333-3333-4333-8333-333333333333",
      ]);
    }
  });
});
