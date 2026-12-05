import { describe, expect, it, vi, afterEach } from "vitest";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";
import { restoreControllerFromServerRecord, fetchAmbiguousWriteRecovery } from "./ambiguous-write-recovery-client";
import { WriteAttemptController } from "./write-attempt-controller";

const LEDGER_ID = "11111111-1111-4111-8111-111111111111";
const scope = { organizationId: "org-1", businessIds: [] as string[] };
const record: AmbiguousWriteRecoveryRecord = {
  version: 1,
  kind: "event",
  scope,
  frozen: {
    idempotencyKey: "idem-key-12345678",
    serializedBody: JSON.stringify({
      eventType: "INVOICE",
      amountPaise: "100",
      entryDate: "2025-01-01",
      description: "Test",
    }),
    path: `/api/bff/financial/ledgers/${LEDGER_ID}/events`,
  },
  formTaintedAfterAmbiguous: false,
};

describe("ambiguous write recovery", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("restores frozen attempt after refresh via server record", () => {
    const controller = restoreControllerFromServerRecord(record, (key) => new WriteAttemptController(key));
    expect(controller.hasUnresolvedAttempt()).toBe(true);
    const retry = controller.prepareSubmit(record.frozen.path, JSON.parse(record.frozen.serializedBody));
    expect(retry.ok).toBe(true);
    if (retry.ok) {
      expect(retry.payload.serializedBody).toBe(record.frozen.serializedBody);
      expect(retry.payload.idempotencyKey).toBe(record.frozen.idempotencyKey);
    }
  });

  it("re-entry blocks changed body until abandon", () => {
    const controller = restoreControllerFromServerRecord(record, (key) => new WriteAttemptController(key));
    controller.onFormEdit();
    const blocked = controller.prepareSubmit(record.frozen.path, { amountPaise: "999" });
    expect(blocked.ok).toBe(false);
    controller.abandonUncertainAttempt();
    const fresh = controller.prepareSubmit(record.frozen.path, { amountPaise: "999" });
    expect(fresh.ok).toBe(true);
    if (fresh.ok) {
      expect(fresh.payload.idempotencyKey).not.toBe(record.frozen.idempotencyKey);
    }
  });

  it("parses unresolved legacy slot from GET", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({
          record: null,
          unresolvedLegacySlot: { idempotencyKey: "idem-key-12345678" },
          message: "reserved",
        }),
      }),
    );
    const loaded = await fetchAmbiguousWriteRecovery(scope);
    expect(loaded.unresolvedLegacySlot?.idempotencyKey).toBe("idem-key-12345678");
    const controller = new WriteAttemptController("fresh-key-00000001");
    controller.holdIdempotencyKeyForReconciliation("idem-key-12345678");
    expect(controller.idempotencyKey).toBe("idem-key-12345678");
    expect(controller.snapshot().ambiguousUncertain).toBe(true);
  });

  it("history check does not require replacing local controller when record exists", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ record }),
      }),
    );
    const loaded = await fetchAmbiguousWriteRecovery(scope);
    expect(loaded.record?.frozen.idempotencyKey).toBe("idem-key-12345678");
    const local = new WriteAttemptController("fresh-key-00000001");
    if (loaded.record) {
      local.restoreFromRecord(loaded.record);
    }
    expect(local.prepareRetry().ok).toBe(true);
  });
});

describe("reversal recovery", () => {
  it("preserves reversal frozen body across restore", () => {
    const reversalRecord: AmbiguousWriteRecoveryRecord = {
      ...record,
      kind: "reversal",
      frozen: {
        ...record.frozen,
        path: `/api/bff/financial/ledgers/${LEDGER_ID}/entries/22222222-2222-4222-8222-222222222222/reverse`,
        serializedBody: JSON.stringify({ description: "Rev", reason: "Oops", reference: null }),
      },
    };
    const controller = restoreControllerFromServerRecord(reversalRecord, (key) => new WriteAttemptController(key));
    const payload = controller.prepareSubmit(reversalRecord.frozen.path, {});
    expect(payload.ok).toBe(true);
    if (payload.ok) {
      expect(payload.payload.serializedBody).toBe(reversalRecord.frozen.serializedBody);
    }
  });
});