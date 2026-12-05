import { describe, expect, it } from "vitest";
import { blocksFinancialWriteNavigation } from "./financial-write-flow-guards";
import { LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE, WriteAttemptController } from "./write-attempt-controller";

const path = "/api/bff/financial/ledgers/l1/events";
const body = { eventType: "INVOICE", amountPaise: "100", entryDate: "2026-01-01", description: "X", reference: null };

describe("legacy slot reconciliation client guards", () => {
  it("blocks prepareSubmit and prepareRetry while holding legacy key", () => {
    const controller = new WriteAttemptController("fresh-key-00000001");
    controller.holdIdempotencyKeyForReconciliation("idem-key-12345678");
    const submit = controller.prepareSubmit(path, body);
    expect(submit.ok).toBe(false);
    expect(controller.prepareRetry().ok).toBe(false);
    if (!submit.ok) {
      expect(submit.message).toBe(LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE);
    }
  });

  it("blocks navigation helper used by new entry and reversal flows", () => {
    expect(
      blocksFinancialWriteNavigation({
        legacySlotReconciliation: true,
        recoveryScopeMismatch: false,
        recoveryPersistFailed: false,
      }),
    ).toBe(true);
    expect(
      blocksFinancialWriteNavigation({
        legacySlotReconciliation: false,
        recoveryScopeMismatch: false,
        recoveryPersistFailed: false,
      }),
    ).toBe(false);
  });

  it("allows submit after successful abandon clears legacy hold", () => {
    const controller = new WriteAttemptController("idem-key-12345678");
    controller.holdIdempotencyKeyForReconciliation("idem-key-12345678");
    controller.abandonUncertainAttempt();
    expect(controller.prepareSubmit(path, body).ok).toBe(true);
  });
});