import { afterEach, describe, expect, it, vi } from "vitest";
import {
  __resetFinancialWriteTimeoutMsForTests,
  __setFinancialWriteTimeoutMsForTests,
  createIdempotencyKey,
  financialWriteJson,
  isWriteRetryable,
  shouldOfferWriteRetry,
} from "./financial-write";
import { reduceWriteSubmitResult } from "./write-submit-flow";

vi.mock("./session-client", () => ({
  getCsrfToken: () => "csrf-test",
}));

const scope = { organizationId: "org-1", businessIds: [] as string[] };
const path = "/api/bff/financial/ledgers/x/events";
const body = { eventType: "INVOICE", amountPaise: "10000" };

describe("financialWriteJson", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.useRealTimers();
    __resetFinancialWriteTimeoutMsForTests();
  });

  it("forwards CSRF and idempotency headers", async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      text: async () => '{"id":"entry-1"}',
    });
    vi.stubGlobal("fetch", fetchMock);
    const key = "idem-key-12345678";
    const result = await financialWriteJson<{ id: string }>(path, scope, { eventType: "INVOICE" }, key);
    expect(result.ok).toBe(true);
    expect(fetchMock).toHaveBeenCalledOnce();
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit;
    expect(init.headers).toMatchObject({
      "X-CSRF-Token": "csrf-test",
      "Idempotency-Key": key,
    });
  });

  it("prefers timeout-specific message over generic body.message", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue({
        ok: false,
        status: 0,
        text: async () => JSON.stringify({ code: "timeout", message: "Request timed out." }),
      }),
    );
    const { writeFailureMessage } = await import("./financial-write");
    const result = await financialWriteJson(path, scope, body, "idem-key-12345678");
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(writeFailureMessage(result)).toMatch(/server may still have posted/i);
    }
  });

  it("returns 409 conflict without retry offer", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue({
        ok: false,
        status: 409,
        text: async () => JSON.stringify({ code: "idempotency_conflict", message: "conflict" }),
      }),
    );
    const key = createIdempotencyKey();
    const result = await financialWriteJson(path, scope, {}, key);
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.status).toBe(409);
      expect(shouldOfferWriteRetry(result)).toBe(false);
      expect(reduceWriteSubmitResult(result).offerRetry).toBe(false);
    }
  });

  it("returns retryable network failure when fetch rejects", async () => {
    const fetchMock = vi.fn().mockRejectedValue(new TypeError("Failed to fetch"));
    vi.stubGlobal("fetch", fetchMock);
    const key = "idem-key-12345678";
    const result = await financialWriteJson(path, scope, body, key);
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.body.code).toBe("network_error");
      expect(isWriteRetryable(result)).toBe(true);
      expect(reduceWriteSubmitResult(result).offerRetry).toBe(true);
    }
  });

  it("reuses idempotency key and identical body on retry after network failure", async () => {
    const fetchMock = vi
      .fn()
      .mockRejectedValueOnce(new TypeError("Failed to fetch"))
      .mockResolvedValueOnce({
        ok: true,
        status: 200,
        text: async () => '{"id":"entry-2"}',
      });
    vi.stubGlobal("fetch", fetchMock);
    const key = "idem-key-12345678";
    const first = await financialWriteJson(path, scope, body, key);
    expect(first.ok).toBe(false);
    const second = await financialWriteJson(path, scope, body, key);
    expect(second.ok).toBe(true);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const init0 = fetchMock.mock.calls[0]?.[1] as RequestInit;
    const init1 = fetchMock.mock.calls[1]?.[1] as RequestInit;
    expect((init0.headers as Record<string, string>)["Idempotency-Key"]).toBe(key);
    expect((init1.headers as Record<string, string>)["Idempotency-Key"]).toBe(key);
    expect(init0.body).toBe(init1.body);
    expect(init0.body).toBe(JSON.stringify(body));
  });

  it("returns ambiguous timeout when the request exceeds the bounded wait", async () => {
    vi.useFakeTimers();
    __setFinancialWriteTimeoutMsForTests(30);
    const fetchMock = vi.fn((_url: string, init?: RequestInit) =>
      new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener("abort", () => {
          reject(new DOMException("The operation was aborted.", "AbortError"));
        });
      }),
    );
    vi.stubGlobal("fetch", fetchMock);
    const key = "idem-key-12345678";
    const pending = financialWriteJson(path, scope, body, key);
    await vi.advanceTimersByTimeAsync(40);
    const result = await pending;
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.body.code).toBe("timeout");
      expect(result.ambiguous).toBe(true);
      expect(reduceWriteSubmitResult(result).offerRetry).toBe(true);
    }
  });
});

describe("write submit pending simulation", () => {
  it("clears pending in finally after network failure", async () => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new TypeError("Failed to fetch")));
    let pending = false;
    async function submitLikeComponent() {
      pending = true;
      try {
        const result = await financialWriteJson(path, scope, body, "idem-key-12345678");
        return reduceWriteSubmitResult(result);
      } finally {
        pending = false;
      }
    }
    const ui = await submitLikeComponent();
    expect(pending).toBe(false);
    expect(ui.offerRetry).toBe(true);
  });
});