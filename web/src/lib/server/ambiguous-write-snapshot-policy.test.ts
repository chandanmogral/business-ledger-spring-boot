import { describe, expect, it } from "vitest";
import { allowedAmbiguousSnapshotPut } from "./ambiguous-write-snapshot-policy";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

const LEDGER_ID = "11111111-1111-4111-8111-111111111111";

function baseRecord(overrides?: Partial<AmbiguousWriteRecoveryRecord>): AmbiguousWriteRecoveryRecord {
  return {
    version: 1,
    kind: "event",
    scope: { organizationId: "org-1", businessIds: [] },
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
    ...overrides,
  };
}

describe("allowedAmbiguousSnapshotPut", () => {
  it("allows identical snapshot", () => {
    const existing = baseRecord();
    expect(allowedAmbiguousSnapshotPut(existing, baseRecord())).toBe(true);
  });

  it("allows monotonic taint false to true only", () => {
    const existing = baseRecord();
    const incoming = baseRecord({ formTaintedAfterAmbiguous: true });
    expect(allowedAmbiguousSnapshotPut(existing, incoming)).toBe(true);
  });

  it("rejects same key with different body", () => {
    const existing = baseRecord();
    const incoming = baseRecord({
      frozen: {
        ...existing.frozen,
        serializedBody: JSON.stringify({ ...JSON.parse(existing.frozen.serializedBody), amountPaise: "200" }),
      },
    });
    expect(allowedAmbiguousSnapshotPut(existing, incoming)).toBe(false);
  });

  it("rejects same key with different path", () => {
    const existing = baseRecord();
    const incoming = baseRecord({
      frozen: { ...existing.frozen, path: "/api/bff/financial/transfers" },
      kind: "transfer",
    });
    expect(allowedAmbiguousSnapshotPut(existing, incoming)).toBe(false);
  });

  it("rejects changed scope", () => {
    const existing = baseRecord();
    const incoming = baseRecord({ scope: { organizationId: "org-1", businessIds: ["biz-1"] } });
    expect(allowedAmbiguousSnapshotPut(existing, incoming)).toBe(false);
  });
});