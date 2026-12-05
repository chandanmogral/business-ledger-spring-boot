import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const reservePreWriteRecoverySnapshot = vi.fn();
const releaseAmbiguousWriteAfterDefinitiveFailure = vi.fn();

vi.mock("./env", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./env")>();
  return {
    ...actual,
    getBffServerConfig: () => ({
      sessionEncryptionKeyBase64: Buffer.alloc(32, 9).toString("base64"),
      sessionEncryptionKeyId: "v1",
      webOrigins: ["http://127.0.0.1:3000"],
      springApiBaseUrl: "http://127.0.0.1:8080",
      databaseUrl: "postgres://local/test",
      cookieSecure: false,
      nodeEnv: "test",
    }),
  };
});

vi.mock("./bff-ambiguous-write", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-ambiguous-write")>();
  return {
    ...actual,
    reservePreWriteRecoverySnapshot: (...args: unknown[]) => reservePreWriteRecoverySnapshot(...args),
    releaseAmbiguousWriteAfterDefinitiveFailure: (...args: unknown[]) =>
      releaseAmbiguousWriteAfterDefinitiveFailure(...args),
    getBlockingAmbiguousWriteKey: vi.fn().mockResolvedValue(null),
  };
});

import { snapshotPersistFailedResponse } from "./bff-ambiguous-write";

import { executeSpringFinancialWrite, type BffWriteContext } from "./bff-financial-write";

const auth: BffWriteContext = {
  accessToken: "token",
  accessContext: { userId: "u1", organizations: [] },
  scope: { organizationId: "org-1", businessIds: [] },
  idempotencyKey: "write-key-12345678",
  sessionToken: "session-opaque",
};

describe("executeSpringFinancialWrite lifecycle", () => {
  beforeEach(() => {
    reservePreWriteRecoverySnapshot.mockReset();
    releaseAmbiguousWriteAfterDefinitiveFailure.mockReset();
    reservePreWriteRecoverySnapshot.mockResolvedValue({ sessionId: "sess-1", requestDigest: "digest-a" });
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ id: "entry-1" }), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        }),
      ),
    );
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("persists snapshot before calling Spring", async () => {
    await executeSpringFinancialWrite({
      auth,
      springPath: "/api/v1/organizations/org-1/ledgers/l1/events",
      springBody: { amountPaise: "100" },
      bffPath: "/api/bff/financial/ledgers/l1/events",
      kind: "event",
    });
    expect(reservePreWriteRecoverySnapshot).toHaveBeenCalledOnce();
    expect(fetch).toHaveBeenCalledOnce();
    expect(reservePreWriteRecoverySnapshot.mock.invocationCallOrder[0]).toBeLessThan(
      (fetch as ReturnType<typeof vi.fn>).mock.invocationCallOrder[0],
    );
  });

  it("does not call Spring when snapshot reservation fails", async () => {
    reservePreWriteRecoverySnapshot.mockResolvedValue(snapshotPersistFailedResponse());
    const result = await executeSpringFinancialWrite({
      auth,
      springPath: "/spring",
      springBody: {},
      bffPath: "/api/bff/financial/transfers",
      kind: "transfer",
    });
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(503);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
      const body = (await result.json()) as { code: string };
      expect(body.code).toBe("recovery_persist_failed");
    }
    expect(fetch).not.toHaveBeenCalled();
  });

  it("retains snapshot after Spring success until client ack", async () => {
    const result = await executeSpringFinancialWrite({
      auth,
      springPath: "/spring",
      springBody: { ok: true },
      bffPath: "/api/bff/financial/transfers",
      kind: "transfer",
    });
    expect(result).toEqual({ id: "entry-1" });
    expect(releaseAmbiguousWriteAfterDefinitiveFailure).not.toHaveBeenCalled();
  });

  it("releases snapshot on definitive 400", async () => {
    releaseAmbiguousWriteAfterDefinitiveFailure.mockResolvedValue(true);
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(JSON.stringify({ error: "bad" }), { status: 400 })),
    );
    await executeSpringFinancialWrite({
      auth,
      springPath: "/spring",
      springBody: {},
      bffPath: "/api/bff/financial/transfers",
      kind: "transfer",
    });
    expect(releaseAmbiguousWriteAfterDefinitiveFailure).toHaveBeenCalledWith(
      auth.sessionToken,
      auth.idempotencyKey,
      "digest-a",
    );
  });

  it("returns 503 when definitive rejection cleanup CAS fails", async () => {
    releaseAmbiguousWriteAfterDefinitiveFailure.mockResolvedValue(false);
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(JSON.stringify({ error: "bad" }), { status: 400 })),
    );
    const result = await executeSpringFinancialWrite({
      auth,
      springPath: "/spring",
      springBody: {},
      bffPath: "/api/bff/financial/transfers",
      kind: "transfer",
    });
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(503);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
      const body = (await result.json()) as { code: string };
      expect(body.code).toBe("recovery_clear_failed");
    }
  });

  it("retains snapshot on upstream 502", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(new Response("bad", { status: 502 })));
    await executeSpringFinancialWrite({
      auth,
      springPath: "/spring",
      springBody: {},
      bffPath: "/api/bff/financial/transfers",
      kind: "transfer",
    });
    expect(releaseAmbiguousWriteAfterDefinitiveFailure).not.toHaveBeenCalled();
  });
});