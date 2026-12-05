import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";
import type { BffWriteContext } from "./bff-financial-write";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const resolveSessionView = vi.fn();
const reserveAndPersistAmbiguousWrite = vi.fn();

vi.mock("./env", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./env")>();
  return {
    ...actual,
    getBffServerConfig: () => ({
      sessionEncryptionKeyBase64: TEST_KEY,
      sessionEncryptionKeyId: "v1",
      webOrigins: ["http://127.0.0.1:3000"],
      springApiBaseUrl: "http://127.0.0.1:8080",
      databaseUrl: "postgres://local/test",
      cookieSecure: false,
      nodeEnv: "test",
    }),
  };
});

vi.mock("./bff-session-service", () => ({
  resolveSessionView: (...args: unknown[]) => resolveSessionView(...args),
  verifyCsrf: vi.fn(),
}));

vi.mock("./bff-session-repository", () => ({
  findBffSessionByTokenHash: vi.fn(),
  clearAmbiguousWriteState: vi.fn(),
  casUpdateAmbiguousWriteCiphertext: vi.fn(),
  reserveAndPersistAmbiguousWrite: (...args: unknown[]) => reserveAndPersistAmbiguousWrite(...args),
  casClearAmbiguousWriteState: vi.fn(),
}));

vi.mock("./bff-ambiguous-write", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-ambiguous-write")>();
  return {
    ...actual,
    getBlockingAmbiguousWriteKey: vi.fn().mockResolvedValue(null),
  };
});

import { executeSpringFinancialWrite } from "./bff-financial-write";

function sessionRow(sessionId: string): BffSessionRow {
  const created = new Date();
  const key = Buffer.alloc(32, 9);
  const creds = JSON.stringify({
    accessToken: "access-token",
    accessExpiresAt: new Date(Date.now() + 600_000).toISOString(),
    refreshToken: "refresh",
  });
  return {
    id: sessionId,
    userId: "user-1",
    backendRefreshFamilyId: "fam-1",
    credentialCiphertext: encryptAesGcm(creds, key),
    credentialKeyId: "v1",
    csrfTokenHash: sha256("csrf-good"),
    createdAt: created,
    absoluteExpiresAt: absoluteExpiresAt(created),
    idleExpiresAt: idleExpiresAt(created),
    lastActivityAt: created,
    revokedAt: null,
    refreshLockedUntil: null,
    ambiguousWriteCiphertext: null,
    ambiguousWriteSlotKey: null,
    ambiguousWriteRequestDigest: null,
  };
}

const auth: BffWriteContext = {
  accessToken: "token",
  accessContext: { userId: "u1", organizations: [] },
  scope: { organizationId: "org-1", businessIds: [] },
  idempotencyKey: "write-key-12345678",
  sessionToken: "session-opaque",
};

describe("executeSpringFinancialWrite reservation failures (real snapshot path)", () => {
  beforeEach(() => {
    reserveAndPersistAmbiguousWrite.mockReset();
    resolveSessionView.mockResolvedValue({
      row: sessionRow("sess-1"),
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    vi.stubGlobal("fetch", vi.fn());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("returns generic no-store 503 and skips Spring when persistence rejects", async () => {
    reserveAndPersistAmbiguousWrite.mockRejectedValue(new Error("db down"));
    const result = await executeSpringFinancialWrite({
      auth,
      springPath: "/spring",
      springBody: { amountPaise: "100" },
      bffPath: "/api/bff/financial/transfers",
      kind: "transfer",
    });
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(503);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
      const body = (await result.json()) as { code: string; error: string };
      expect(body.code).toBe("recovery_persist_failed");
      expect(JSON.stringify(body)).not.toContain("db");
    }
    expect(fetch).not.toHaveBeenCalled();
  });
});