import { describe, expect, it } from "vitest";
import { canPostLedgerEntry, canReverse, canTransfer } from "./write-capabilities";

describe("write capabilities presentation", () => {
  it("gates post, transfer, and reversal independently", () => {
    expect(canPostLedgerEntry(["write.ledger_entry"])).toBe(true);
    expect(canPostLedgerEntry(["write.transfer"])).toBe(false);
    expect(canTransfer(["write.transfer"])).toBe(true);
    expect(canReverse(["write.reversal"])).toBe(true);
    expect(canReverse(["write.ledger_entry"])).toBe(false);
  });
});