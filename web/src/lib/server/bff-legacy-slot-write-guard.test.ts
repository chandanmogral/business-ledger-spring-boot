import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const resolveSessionView = vi.fn();
const reserveAndPersistAmbiguousWrite = vi.fn();
const findBffSessionByTokenHash = vi.fn();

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

vi.mock("./bff-session-repository", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-session-repository")>();
  return {
    ...actual,
    reserveAndPersistAmbiguousWrite: (...args: unknown[]) => reserveAndPersistAmbiguousWrite(...args),
    findBffSessionByTokenHash: (...args: unknown[]) => findBffSessionByTokenHash(...args),
  };
});

import { executeSpringFinancialWrite } from "./bff-financial-write";
import { reservePreWriteRecoverySnapshot } from "./bff-ambiguous-write";

const LEDGER_ID = "11111111-1111-4111-8111-111111111111";

const sampleRecord: AmbiguousWriteRecoveryRecord = {
  version: 1,
  kind: "event",
  scope: { organizationId: "org-1", businessIds: [] },
  frozen: {
    idempotencyKey: "idem-key-12345678",
    serializedBody: JSON.stringify({
      eventType: "INVOICE",
      amountPaise: "99999",
      entryDate: "2025-01-01",
      description: "Different body",
    }),
    path: `/api/bff/financial/ledgers/${LEDGER_ID}/events`,
  },
  formTaintedAfterAmbiguous: false,
};

function legacySlotRow(sessionId: string): BffSessionRow {
  const created = new Date();
  const key = Buffer.alloc(32, 9);
  return {
    id: sessionId,
    userId: "user-1",
    backendRefreshFamilyId: "fam-1",
    credentialCiphertext: encryptAesGcm(
      JSON.stringify({
        accessToken: "access-token",
        accessExpiresAt: new Date(Date.now() + 600_000).toISOString(),
        refreshToken: "refresh",
      }),
      key,
    ),
    credentialKeyId: "v1",
    csrfTokenHash: sha256("csrf-good"),
    createdAt: created,
    absoluteExpiresAt: absoluteExpiresAt(created),
    idleExpiresAt: idleExpiresAt(created),
    lastActivityAt: created,
    revokedAt: null,
    refreshLockedUntil: null,
    ambiguousWriteCiphertext: null,
    ambiguousWriteSlotKey: "idem-key-12345678",
    ambiguousWriteRequestDigest: null,
  };
}

describe("legacy slot without snapshot write guard", () => {
  beforeEach(() => {
    reserveAndPersistAmbiguousWrite.mockReset();
    resolveSessionView.mockResolvedValue({
      row: legacySlotRow("sess-1"),
      view: { authenticated: true },
      credentials: {
        accessToken: "t",
        accessExpiresAt: new Date(Date.now() + 600_000).toISOString(),
        refreshToken: "r",
      },
    });
    findBffSessionByTokenHash.mockResolvedValue(legacySlotRow("sess-1"));
    vi.stubGlobal("fetch", vi.fn());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("rejects reserve with 409 unresolved_legacy_write for same key", async () => {
    const result = await reservePreWriteRecoverySnapshot("session-opaque", sampleRecord);
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(409);
      const body = (await result.json()) as { code: string };
      expect(body.code).toBe("unresolved_legacy_write");
    }
    expect(reserveAndPersistAmbiguousWrite).not.toHaveBeenCalled();
  });

  it("does not call Spring when execute hits legacy slot", async () => {
    const result = await executeSpringFinancialWrite({
      auth: {
        accessToken: "token",
        accessContext: { userId: "u1", organizations: [] },
        scope: { organizationId: "org-1", businessIds: [] },
        idempotencyKey: "idem-key-12345678",
        sessionToken: "session-opaque",
      },
      springPath: "/spring",
      springBody: { amountPaise: "99999" },
      bffPath: `/api/bff/financial/ledgers/${LEDGER_ID}/events`,
      kind: "event",
    });
    expect(result).toBeInstanceOf(Response);
    expect(fetch).not.toHaveBeenCalled();
    expect(reserveAndPersistAmbiguousWrite).not.toHaveBeenCalled();
  });
});