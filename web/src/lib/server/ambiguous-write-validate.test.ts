import { describe, expect, it } from "vitest";
import { validateAmbiguousWriteRecoveryRecord } from "./ambiguous-write-validate";

const LEDGER_ID = "11111111-1111-4111-8111-111111111111";
const ENTRY_ID = "22222222-2222-4222-8222-222222222222";
const scope = { organizationId: "org-1", businessIds: [] as string[] };

function validEventRecord(extra?: Record<string, unknown>) {
  return {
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
    ...extra,
  };
}

describe("validateAmbiguousWriteRecoveryRecord", () => {
  it("accepts a well-formed event record", () => {
    expect(validateAmbiguousWriteRecoveryRecord(validEventRecord(), scope)).toBeNull();
  });

  it("rejects forged arbitrary paths", () => {
    const record = validEventRecord();
    record.frozen.path = "/api/bff/financial/admin/export";
    expect(validateAmbiguousWriteRecoveryRecord(record, scope)).toBe("Path does not match kind");
  });

  it("rejects kind/path mismatch", () => {
    const record = validEventRecord({ kind: "transfer" });
    expect(validateAmbiguousWriteRecoveryRecord(record, scope)).toBe("Path does not match kind");
  });

  it("rejects organization scope drift", () => {
    const record = validEventRecord({
      scope: { organizationId: "org-2", businessIds: [] },
    });
    expect(validateAmbiguousWriteRecoveryRecord(record, scope)).toBe("Scope mismatch");
  });

  it("rejects malformed serialized JSON", () => {
    const record = validEventRecord();
    record.frozen.serializedBody = "{not-json";
    expect(validateAmbiguousWriteRecoveryRecord(record, scope)).toBe("Invalid serialized body");
  });

  it("rejects oversized serialized body", () => {
    const record = validEventRecord();
    record.frozen.serializedBody = JSON.stringify({ blob: "x".repeat(5000) });
    expect(validateAmbiguousWriteRecoveryRecord(record, scope)).toBe("Payload too large");
  });

  it("rejects reversal without required body fields", () => {
    const record = {
      version: 1,
      kind: "reversal",
      scope,
      frozen: {
        idempotencyKey: "idem-key-12345678",
        serializedBody: JSON.stringify({ description: "x" }),
        path: `/api/bff/financial/ledgers/${LEDGER_ID}/entries/${ENTRY_ID}/reverse`,
      },
      formTaintedAfterAmbiguous: false,
    };
    expect(validateAmbiguousWriteRecoveryRecord(record, scope)).toBe("Body shape invalid");
  });
});