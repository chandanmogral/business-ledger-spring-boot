import { describe, expect, it } from "vitest";
import { mergeCreatedAccount, normalBalanceFor, parseCreateGlAccountBody } from "./gl-account";

const PARENT = "22222222-2222-4222-8222-222222222222";

describe("chart of accounts create contract", () => {
  it("accepts the documented fields and the server normal-balance rule", () => {
    const parsed = parseCreateGlAccountBody({
      code: " 1000 ",
      name: " Bank ",
      accountType: "ASSET",
      normalBalance: "DEBIT",
      parentAccountId: PARENT,
    });
    expect(parsed).toEqual({
      ok: true,
      body: {
        code: "1000",
        name: "Bank",
        accountType: "ASSET",
        normalBalance: "DEBIT",
        parentAccountId: PARENT,
      },
    });
    expect(normalBalanceFor("REVENUE")).toBe("CREDIT");
    expect(normalBalanceFor("EXPENSE")).toBe("DEBIT");
  });

  it("rejects unknown fields, an incompatible balance, and a blank code", () => {
    expect(parseCreateGlAccountBody({ code: "1000", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT", seed: true }).ok).toBe(
      false,
    );
    expect(
      parseCreateGlAccountBody({ code: "4000", name: "Sales", accountType: "REVENUE", normalBalance: "DEBIT" }).ok,
    ).toBe(false);
    expect(parseCreateGlAccountBody({ code: " ", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT" }).ok).toBe(false);
    expect(parseCreateGlAccountBody({ code: "1000", name: "Bank", accountType: "CASH", normalBalance: "DEBIT" }).ok).toBe(false);
  });

  it("puts a newly created account into the active list used by ledger selectors", () => {
    const existing = { id: "a", code: "2000", name: "Payable" };
    const created = { id: "b", code: "1000", name: "Bank" };
    const refreshed = mergeCreatedAccount([existing], created);
    expect(refreshed.map((row) => row.code)).toEqual(["1000", "2000"]);
    expect(mergeCreatedAccount(refreshed, created)).toHaveLength(2);
  });
});
