import { describe, expect, it } from "vitest";
import { accessProblems, planAccessChanges, type DirectoryAssignment } from "./access-diff";
import type { ProvisionAssignment } from "./provision-user";

const A = "biz-a";
const B = "biz-b";

function row(businessId: string, role: string, scope: "ALL" | "SELECTED", ledgerIds: string[] = []): DirectoryAssignment {
  return { businessId, businessName: businessId, role, ledgerScope: scope, ledgerIds };
}

function edit(businessId: string, role: ProvisionAssignment["role"], allLedgers: boolean, ledgerIds: string[] = []): ProvisionAssignment {
  return { businessId, role, allLedgers, ledgerIds };
}

describe("planAccessChanges", () => {
  it("does nothing when access is unchanged", () => {
    const before = [row(A, "LEDGER_VIEWER", "SELECTED", ["l1", "l2"])];
    expect(planAccessChanges(before, { [A]: edit(A, "LEDGER_VIEWER", false, ["l2", "l1"]) }, new Set([A]))).toEqual([]);
  });

  it("assigns a new business and narrows it to picked ledgers", () => {
    expect(planAccessChanges([], { [A]: edit(A, "LEDGER_LOGGER", false, ["l1"]) }, new Set([A]))).toEqual([
      { kind: "assign", businessId: A, role: "LEDGER_LOGGER" },
      { kind: "setLedgers", businessId: A, allLedgers: false, ledgerIds: ["l1"] },
    ]);
  });

  it("revokes a removed business and ignores businesses the caller cannot edit", () => {
    const before = [row(A, "LEDGER_VIEWER", "ALL"), row(B, "LEDGER_VIEWER", "ALL")];
    expect(planAccessChanges(before, {}, new Set([A]))).toEqual([{ kind: "revoke", businessId: A }]);
  });

  it("narrows ledgers before raising the role, and widens after", () => {
    const before = [row(A, "LEDGER_VIEWER", "ALL"), row(B, "LEDGER_VIEWER", "SELECTED", ["l9"])];
    const after = { [A]: edit(A, "LEDGER_LOGGER", false, ["l1"]), [B]: edit(B, "LEDGER_LOGGER", true) };
    expect(planAccessChanges(before, after, new Set([A, B]))).toEqual([
      { kind: "setLedgers", businessId: A, allLedgers: false, ledgerIds: ["l1"] },
      { kind: "changeRole", businessId: A, role: "LEDGER_LOGGER" },
      { kind: "changeRole", businessId: B, role: "LEDGER_LOGGER" },
      { kind: "setLedgers", businessId: B, allLedgers: true },
    ]);
  });

  it("gives a promoted business admin every ledger", () => {
    const before = [row(A, "LEDGER_VIEWER", "SELECTED", ["l1"])];
    expect(planAccessChanges(before, { [A]: edit(A, "BUSINESS_ADMIN", false, ["l1"]) }, new Set([A]))).toEqual([
      { kind: "changeRole", businessId: A, role: "BUSINESS_ADMIN" },
      { kind: "setLedgers", businessId: A, allLedgers: true },
    ]);
  });
});

describe("accessProblems", () => {
  it("flags a business with no ledgers picked", () => {
    expect(accessProblems({ [A]: edit(A, "LEDGER_VIEWER", false, []) })).toHaveLength(1);
    expect(accessProblems({ [A]: edit(A, "BUSINESS_ADMIN", false, []) })).toEqual([]);
  });
});
