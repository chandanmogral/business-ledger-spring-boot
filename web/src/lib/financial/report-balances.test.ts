import { describe, expect, it } from "vitest";
import {
  joinReportBalances,
  ledgersAcrossBusinessesCaption,
  presentReportOverview,
  reportPurposeLabel,
  REPORT_ACCESS_DENIED,
  REPORT_EMPTY_SCOPE,
  REPORT_LOAD_ERROR,
  REPORT_PURPOSE_ERROR,
  REPORT_UNMATCHED,
  type ReportOverviewLedger,
  type ReportPurposeLedger,
} from "./report-balances";

const overview: ReportOverviewLedger[] = [
  { ledgerId: "sup-1", displayName: "B2SUPP", businessId: "bhramhari", balancePaise: "900000" },
  { ledgerId: "sup-2", displayName: "B2SUPP", businessId: "bhramhari", balancePaise: "0" },
  { ledgerId: "ar-1", displayName: "BHRAMHARI LEDGER", businessId: "bhramhari", balancePaise: "1500000" },
  { ledgerId: "ar-2", displayName: "SHANKARA LEDGER", businessId: "shankara", balancePaise: "0" },
];

const purposes: ReportPurposeLedger[] = [
  { id: "sup-1", businessId: "bhramhari", direction: "PAYABLE" },
  { id: "sup-2", businessId: "bhramhari", direction: "PAYABLE" },
  { id: "ar-1", businessId: "bhramhari", direction: "RECEIVABLE" },
  { id: "ar-2", businessId: "shankara", direction: "RECEIVABLE" },
];

describe("joinReportBalances", () => {
  it("sums overview balances by the purpose joined on ledger id", () => {
    const joined = joinReportBalances(overview, purposes);
    expect(joined.totals).toEqual({
      receivablePaise: "1500000",
      payablePaise: "900000",
      netPaise: "600000",
      ledgerCount: 4,
      businessCount: 2,
      unclassifiedLedgerCount: 0,
    });
    expect(joined.rows.map((row) => row.displayName)).toEqual([
      "B2SUPP",
      "B2SUPP",
      "BHRAMHARI LEDGER",
      "SHANKARA LEDGER",
    ]);
    expect(joined.rows.map((row) => reportPurposeLabel(row.purpose))).toEqual([
      "Supplier",
      "Supplier",
      "Customer",
      "Customer",
    ]);
    expect(ledgersAcrossBusinessesCaption(2)).toBe("Across 2 businesses");
    expect(ledgersAcrossBusinessesCaption(1)).toBe("Across 1 business");
  });

  it("uses the overview balance when the ledger list balance would differ", () => {
    const joined = joinReportBalances(
      [{ ledgerId: "ar-1", displayName: "Customer", businessId: "biz", balancePaise: "1500" }],
      [{ id: "ar-1", businessId: "biz", direction: "RECEIVABLE" }],
    );
    expect(joined.totals?.receivablePaise).toBe("1500");
    expect(joined.totals?.payablePaise).toBe("0");
    expect(joined.totals?.netPaise).toBe("1500");
  });

  it("keeps a negative balance on its purpose and excludes a missing purpose", () => {
    const joined = joinReportBalances(
      [
        { ledgerId: "ar", displayName: "Customer", businessId: "biz", balancePaise: "-500" },
        { ledgerId: "ap", displayName: "Supplier", businessId: "biz", balancePaise: "-250" },
        { ledgerId: "none", displayName: "Unclassified", businessId: "biz", balancePaise: "999" },
      ],
      [
        { id: "ar", businessId: "biz", direction: "RECEIVABLE" },
        { id: "ap", businessId: "biz", direction: "PAYABLE" },
        { id: "none", businessId: "biz", direction: null },
      ],
    );
    expect(joined.totals).toMatchObject({
      receivablePaise: "-500",
      payablePaise: "-250",
      netPaise: "-250",
      ledgerCount: 3,
      businessCount: 1,
      unclassifiedLedgerCount: 1,
    });
    expect(reportPurposeLabel(joined.rows[2].purpose)).toBe("Purpose not recorded");
  });

  it("does not treat an unknown purpose as payable", () => {
    const joined = joinReportBalances(
      [{ ledgerId: "x", displayName: "Mystery", businessId: "biz", balancePaise: "800" }],
      [{ id: "x", businessId: "biz", direction: "DEBIT" }],
    );
    expect(joined.totals).toMatchObject({
      receivablePaise: "0",
      payablePaise: "0",
      netPaise: "0",
      unclassifiedLedgerCount: 1,
    });
    expect(reportPurposeLabel(joined.rows[0].purpose)).toBe("Purpose not recorded");
  });

  it("sums exact minor units past the floating-point safe integer range", () => {
    const joined = joinReportBalances(
      [
        { ledgerId: "ar", displayName: "Customer", businessId: "biz", balancePaise: "9007199254740993" },
        { ledgerId: "ap", displayName: "Supplier", businessId: "biz", balancePaise: "1" },
      ],
      [
        { id: "ar", businessId: "biz", direction: "RECEIVABLE" },
        { id: "ap", businessId: "biz", direction: "PAYABLE" },
      ],
    );
    expect(joined.totals?.receivablePaise).toBe("9007199254740993");
    expect(joined.totals?.payablePaise).toBe("1");
    expect(joined.totals?.netPaise).toBe("9007199254740992");
  });

  it("returns real zeros when the authorized scope has no ledgers", () => {
    const joined = joinReportBalances([], []);
    expect(joined.totals).toEqual({
      receivablePaise: "0",
      payablePaise: "0",
      netPaise: "0",
      ledgerCount: 0,
      businessCount: 0,
      unclassifiedLedgerCount: 0,
    });
  });

  it("does not guess totals when a balance cannot be matched to a purpose", () => {
    const missing = joinReportBalances(overview, purposes.slice(0, 3));
    expect(missing.totals).toBeNull();
    expect(reportPurposeLabel(missing.rows[3].purpose)).toBe("Purpose unavailable");

    const extra = joinReportBalances(overview, [
      ...purposes,
      { id: "other", businessId: "bhramhari", direction: "PAYABLE" },
    ]);
    expect(extra.totals).toBeNull();

    const conflict = joinReportBalances(overview, [
      { ...purposes[0], businessId: "other-business" },
      ...purposes.slice(1),
    ]);
    expect(conflict.totals).toBeNull();
    expect(conflict.rows[0].purpose).toBe("unmatched");

    const duplicateOverview = joinReportBalances([overview[0], overview[0]], [purposes[0]]);
    expect(duplicateOverview.totals).toBeNull();
    expect(duplicateOverview.rows.every((row) => row.purpose === "unmatched")).toBe(true);

    const duplicatePurpose = joinReportBalances(
      [overview[0]],
      [purposes[0], { ...purposes[0] }],
    );
    expect(duplicatePurpose.totals).toBeNull();

    const invalid = joinReportBalances(
      [{ ledgerId: "ar", displayName: "Customer", businessId: "biz", balancePaise: "12.5" }],
      [{ id: "ar", businessId: "biz", direction: "RECEIVABLE" }],
    );
    expect(invalid.totals).toBeNull();
    expect(invalid.rows[0].balancePaise).toBeNull();
  });
});

describe("presentReportOverview", () => {
  const base = {
    organizationBusinessCount: 2,
    overview: "ready" as const,
    purposes: "ready" as const,
    overviewLedgers: overview,
    purposeLedgers: purposes,
  };

  it("keeps loading, access denial, an empty organization, and an API error distinct", () => {
    expect(presentReportOverview({ ...base, overview: "loading", purposes: "loading" })).toEqual({ kind: "loading" });
    expect(presentReportOverview({ ...base, overview: "denied" })).toEqual({
      kind: "access-denied",
      message: REPORT_ACCESS_DENIED,
    });
    expect(presentReportOverview({ ...base, organizationBusinessCount: 0, overview: "ready" })).toEqual({
      kind: "empty-scope",
      message: REPORT_EMPTY_SCOPE,
    });
    expect(presentReportOverview({ ...base, overview: "error", overviewLedgers: null })).toEqual({
      kind: "api-error",
      message: REPORT_LOAD_ERROR,
    });
    for (const model of [
      presentReportOverview({ ...base, overview: "loading" }),
      presentReportOverview({ ...base, overview: "denied" }),
      presentReportOverview({ ...base, overview: "error", overviewLedgers: null }),
      presentReportOverview({ ...base, organizationBusinessCount: 0 }),
    ]) {
      expect(model.kind === "ready").toBe(false);
      expect(JSON.stringify(model)).not.toContain("receivablePaise");
    }
  });

  it("does not show zero totals when purposes fail to load or cannot be matched", () => {
    const failed = presentReportOverview({ ...base, purposes: "error", purposeLedgers: null });
    expect(failed.kind).toBe("unavailable");
    if (failed.kind === "unavailable") {
      expect(failed.message).toBe(REPORT_PURPOSE_ERROR);
      expect(JSON.stringify(failed)).not.toContain("receivablePaise");
      expect(failed.rows).toHaveLength(4);
    }

    const unmatched = presentReportOverview({ ...base, purposeLedgers: purposes.slice(0, 2) });
    expect(unmatched).toMatchObject({ kind: "unavailable", message: REPORT_UNMATCHED });
  });

  it("returns scoped totals only from a reliable join", () => {
    const ready = presentReportOverview(base);
    expect(ready.kind).toBe("ready");
    if (ready.kind === "ready") {
      expect(ready.totals.netPaise).toBe("600000");
      expect(ready.totals.ledgerCount).toBe(4);
      expect(ready.totals.businessCount).toBe(2);
      expect(ready.unclassifiedNotice).toBeNull();
    }
  });

  it("explains ledgers left out of the purpose totals", () => {
    const ready = presentReportOverview({
      ...base,
      overviewLedgers: [
        overview[0],
        { ledgerId: "none", displayName: "Old", businessId: "bhramhari", balancePaise: "50" },
      ],
      purposeLedgers: [
        purposes[0],
        { id: "none", businessId: "bhramhari", direction: null },
      ],
    });
    expect(ready.kind).toBe("ready");
    if (ready.kind === "ready") {
      expect(ready.totals.payablePaise).toBe("900000");
      expect(ready.totals.receivablePaise).toBe("0");
      expect(ready.unclassifiedNotice).toMatch(/1 ledger has no purpose recorded/);
      expect(ready.unclassifiedNotice).toMatch(/not treated as payable/);
    }
  });
});
