import { describe, expect, it } from "vitest";
import type { WriteResult } from "./financial-write";
import { reduceWriteSubmitResult } from "./write-submit-flow";

describe("reduceWriteSubmitResult", () => {
  it("offers retry for retryable failures only", () => {
    const network: WriteResult<unknown> = {
      ok: false,
      status: 0,
      body: { code: "network_error" },
      retryable: true,
    };
    const conflict: WriteResult<unknown> = {
      ok: false,
      status: 409,
      body: { code: "idempotency_conflict", message: "Different body" },
    };
    expect(reduceWriteSubmitResult(network).offerRetry).toBe(true);
    expect(reduceWriteSubmitResult(conflict).offerRetry).toBe(false);
    expect(reduceWriteSubmitResult({ ok: true, data: { id: "1" } }).success).toBe(true);
  });
});