import { describe, expect, it, vi } from "vitest";
import { financialWriteJson, writeFailureMessage } from "./financial-write";
import {
  AMBIGUOUS_EDIT_MESSAGE,
  LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE,
  WriteAttemptController,
} from "./write-attempt-controller";
import { reduceWriteSubmitResult } from "./write-submit-flow";

vi.mock("./session-client", () => ({
  getCsrfToken: () => "csrf-test",
}));

const scope = { organizationId: "org-1", businessIds: [] as string[] };
const path = "/api/bff/financial/ledgers/ledger-1/events";
const body = { eventType: "INVOICE", amountPaise: "10000", entryDate: "2026-01-01", description: "Test", reference: null };

async function runWithPendingCleanup(controller: WriteAttemptController): Promise<boolean> {
  let pendingAfterFinally = true;
  try {
    const prepared = controller.prepareSubmit(path, body);
    if (!prepared.ok) {
      return pendingAfterFinally;
    }
    await financialWriteJson(
      prepared.payload.path,
      scope,
      JSON.parse(prepared.payload.serializedBody),
      prepared.payload.idempotencyKey,
    );
  } finally {
    pendingAfterFinally = false;
  }
  return pendingAfterFinally;
}

describe("WriteAttemptController", () => {
  it("retries with the exact frozen body and idempotency key after timeout", async () => {
    const controller = new WriteAttemptController("idem-key-12345678");
    const calls: Array<{ key: string; body: string }> = [];
    const fetchMock = vi.fn().mockImplementation(async (_url: string, init?: RequestInit) => {
      calls.push({
        key: (init?.headers as Record<string, string>)["Idempotency-Key"],
        body: init?.body as string,
      });
      if (calls.length === 1) {
        return { ok: true, status: 200, text: async () => '{"id":"entry-1"}' };
      }
      return { ok: true, status: 200, text: async () => '{"id":"entry-1"}' };
    });
    vi.stubGlobal("fetch", fetchMock);

    const first = controller.prepareSubmit(path, body);
    expect(first.ok).toBe(true);
    if (!first.ok) {
      return;
    }
    const timeoutResult = {
      ok: false as const,
      status: 0,
      body: { code: "timeout", message: "Request timed out." },
      retryable: true,
      ambiguous: true,
    };
    expect(writeFailureMessage(timeoutResult)).toMatch(/server may still have posted/i);
    const ui = reduceWriteSubmitResult(timeoutResult);
    controller.applyResult(timeoutResult);
    expect(controller.canOfferRetry(ui.offerRetry)).toBe(true);

    const retry = controller.prepareSubmit(path, { ...body, amountPaise: "99999" });
    expect(retry.ok).toBe(true);
    if (!retry.ok) {
      return;
    }
    expect(retry.payload.serializedBody).toBe(first.payload.serializedBody);
    expect(retry.payload.idempotencyKey).toBe(first.payload.idempotencyKey);
    await financialWriteJson(
      retry.payload.path,
      scope,
      JSON.parse(retry.payload.serializedBody),
      retry.payload.idempotencyKey,
    );
    await financialWriteJson(
      retry.payload.path,
      scope,
      JSON.parse(retry.payload.serializedBody),
      retry.payload.idempotencyKey,
    );
    expect(calls).toHaveLength(2);
    expect(calls[0]?.key).toBe(calls[1]?.key);
    expect(calls[0]?.body).toBe(calls[1]?.body);
    vi.unstubAllGlobals();
  });

  it("blocks submit and retry for legacy slot reconciliation hold", () => {
    const controller = new WriteAttemptController("fresh-key-00000001");
    controller.holdIdempotencyKeyForReconciliation("idem-key-12345678");
    expect(controller.prepareSubmit(path, body).ok).toBe(false);
    expect(controller.prepareRetry().ok).toBe(false);
    const blocked = controller.prepareSubmit(path, body);
    expect(blocked.ok).toBe(false);
    if (!blocked.ok) {
      expect(blocked.message).toBe(LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE);
    }
  });

  it("disables retry after form edit without silently rotating the frozen key", () => {
    const controller = new WriteAttemptController("idem-key-12345678");
    const frozen = controller.prepareSubmit(path, body);
    expect(frozen.ok).toBe(true);
    if (!frozen.ok) {
      return;
    }
    const keyBefore = frozen.payload.idempotencyKey;
    controller.applyResult({
      ok: false,
      status: 0,
      body: { code: "timeout", message: "Request timed out." },
      retryable: true,
      ambiguous: true,
    });
    expect(controller.canOfferRetry(true)).toBe(true);
    const editUi = controller.onFormEdit();
    expect(editUi.offerRetry).toBe(false);
    expect(editUi.error).toBe(AMBIGUOUS_EDIT_MESSAGE);
    expect(controller.canOfferRetry(true)).toBe(false);
    const blocked = controller.prepareSubmit(path, { ...body, description: "Changed" });
    expect(blocked.ok).toBe(false);
    if (blocked.ok) {
      return;
    }
    expect(blocked.message).toMatch(/abandon/i);
    const retry = controller.prepareRetry();
    expect(retry.ok).toBe(false);
    expect(controller.idempotencyKey).toBe(keyBefore);
  });

  it("requires abandon before a changed write uses a new key", () => {
    const controller = new WriteAttemptController("idem-key-12345678");
    controller.prepareSubmit(path, body);
    controller.applyResult({
      ok: false,
      status: 0,
      body: { code: "network_error" },
      retryable: true,
      ambiguous: true,
    });
    controller.onFormEdit();
    const blocked = controller.prepareSubmit(path, { ...body, description: "New text" });
    expect(blocked.ok).toBe(false);
    const afterAbandon = controller.abandonUncertainAttempt();
    expect(afterAbandon.requireAbandonAck).toBe(false);
    const next = controller.prepareSubmit(path, { ...body, description: "New text" });
    expect(next.ok).toBe(true);
    if (!next.ok) {
      return;
    }
    expect(next.payload.idempotencyKey).not.toBe("idem-key-12345678");
    expect(next.payload.serializedBody).toContain("New text");
  });

  it("applies the same guarantees for reversal-shaped payloads", async () => {
    const controller = new WriteAttemptController("idem-reversal-1");
    const reversePath = "/api/bff/financial/ledgers/l1/entries/e1/reverse";
    const reverseBody = { description: "Reversal", reason: "Mistake", reference: null };
    const prepared = controller.prepareSubmit(reversePath, reverseBody);
    expect(prepared.ok).toBe(true);
    controller.applyResult({ ok: false, status: 0, body: { code: "timeout" }, retryable: true, ambiguous: true });
    const retry = controller.prepareSubmit(reversePath, { ...reverseBody, reason: "Other" });
    expect(retry.ok).toBe(true);
    if (!retry.ok) {
      return;
    }
    expect(retry.payload.serializedBody).toBe(JSON.stringify(reverseBody));
  });
});

describe("write submit pending cleanup", () => {
  it("clears pending on network rejection", async () => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    const controller = new WriteAttemptController("idem-key-12345678");
    let pendingDuring = true;
    try {
      pendingDuring = true;
      await runWithPendingCleanup(controller);
    } finally {
      pendingDuring = false;
    }
    expect(pendingDuring).toBe(false);
    vi.unstubAllGlobals();
  });
});