import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const resolveSessionView = vi.fn();
const casClearAmbiguousWriteCiphertextIfUnchanged = vi.fn();
const findAmbiguousWriteColumnsBySessionId = vi.fn();
const casUpdateAmbiguousWriteCiphertext = vi.fn();
const reserveAndPersistAmbiguousWrite = vi.fn();
const casClearAmbiguousWriteState = vi.fn();
const casClearAmbiguousWriteLegacyV16Slot = vi.fn();
const casBackfillAmbiguousWriteRequestDigest = vi.fn();
const isAmbiguousWriteStateEmpty = vi.fn();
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

vi.mock("./bff-session-repository", () => ({
  findBffSessionByTokenHash: (...args: unknown[]) => findBffSessionByTokenHash(...args),
  casClearAmbiguousWriteCiphertextIfUnchanged: (...args: unknown[]) =>
    casClearAmbiguousWriteCiphertextIfUnchanged(...args),
  findAmbiguousWriteColumnsBySessionId: (...args: unknown[]) => findAmbiguousWriteColumnsBySessionId(...args),
  casUpdateAmbiguousWriteCiphertext: (...args: unknown[]) => casUpdateAmbiguousWriteCiphertext(...args),
  reserveAndPersistAmbiguousWrite: (...args: unknown[]) => reserveAndPersistAmbiguousWrite(...args),
  casClearAmbiguousWriteState: (...args: unknown[]) => casClearAmbiguousWriteState(...args),
  casClearAmbiguousWriteLegacyV16Slot: (...args: unknown[]) => casClearAmbiguousWriteLegacyV16Slot(...args),
  casBackfillAmbiguousWriteRequestDigest: (...args: unknown[]) => casBackfillAmbiguousWriteRequestDigest(...args),
  isAmbiguousWriteStateEmpty: (...args: unknown[]) => isAmbiguousWriteStateEmpty(...args),
}));

vi.mock("./http/bff-route", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./http/bff-route")>();
  return {
    ...actual,
    getSessionTokenOrNull: vi.fn().mockResolvedValue("session-opaque"),
  };
});

import { financialWriteRequestDigest } from "./financial-write-request-digest";
import {
  ambiguousWriteAad,
  clearAmbiguousWriteForSession,
  decryptAmbiguousCiphertext,
  encryptAmbiguousRecoveryCiphertext,
  loadAmbiguousWriteForSession,
  loadAmbiguousWriteWithMeta,
  releaseAmbiguousWriteAfterDefinitiveFailure,
  requireSessionForAmbiguousRead,
  reservePreWriteRecoverySnapshot,
  saveAmbiguousWriteForSession,
} from "./bff-ambiguous-write";

const LEDGER_ID = "11111111-1111-4111-8111-111111111111";

const sampleRecord: AmbiguousWriteRecoveryRecord = {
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
};

function sessionRow(
  sessionId: string,
  ciphertext: Buffer | null,
  slotKey: string | null = null,
  requestDigest: string | null = null,
): BffSessionRow {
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
    ambiguousWriteCiphertext: ciphertext,
    ambiguousWriteSlotKey: slotKey,
    ambiguousWriteRequestDigest: requestDigest,
  };
}

describe("decryptAmbiguousCiphertext", () => {
  it("decrypts v1 session-bound envelope for the matching session", () => {
    const ciphertext = encryptAmbiguousRecoveryCiphertext(sampleRecord, "sess-a");
    const decoded = decryptAmbiguousCiphertext(ciphertext, "sess-a");
    expect(decoded.status).toBe("ok");
    if (decoded.status === "ok") {
      expect(decoded.record.frozen.idempotencyKey).toBe("idem-key-12345678");
    }
  });

  it("rejects session-bound envelope copied to another session", () => {
    const ciphertext = encryptAmbiguousRecoveryCiphertext(sampleRecord, "sess-a");
    const decoded = decryptAmbiguousCiphertext(ciphertext, "sess-b");
    expect(decoded.status).toBe("invalid");
  });

  it("treats legacy unbound ciphertext as legacy_unbound", () => {
    const key = Buffer.alloc(32, 9);
    const legacy = encryptAesGcm(JSON.stringify(sampleRecord), key);
    const decoded = decryptAmbiguousCiphertext(legacy, "sess-a");
    expect(decoded.status).toBe("legacy_unbound");
  });

  it("does not let legacy unbound ciphertext decrypt as another session record", () => {
    const key = Buffer.alloc(32, 9);
    const legacy = encryptAesGcm(JSON.stringify(sampleRecord), key);
    expect(decryptAmbiguousCiphertext(legacy, "sess-b").status).toBe("legacy_unbound");
  });
});

describe("bff ambiguous write recovery", () => {
  beforeEach(() => {
    resolveSessionView.mockReset();
    casClearAmbiguousWriteCiphertextIfUnchanged.mockReset();
    casClearAmbiguousWriteCiphertextIfUnchanged.mockResolvedValue(true);
    findAmbiguousWriteColumnsBySessionId.mockReset();
    casUpdateAmbiguousWriteCiphertext.mockReset();
    casUpdateAmbiguousWriteCiphertext.mockResolvedValue(true);
    reserveAndPersistAmbiguousWrite.mockReset();
    casClearAmbiguousWriteState.mockReset();
    casClearAmbiguousWriteLegacyV16Slot.mockReset();
    casBackfillAmbiguousWriteRequestDigest.mockReset();
    isAmbiguousWriteStateEmpty.mockReset();
    isAmbiguousWriteStateEmpty.mockResolvedValue(true);
    findBffSessionByTokenHash.mockReset();
  });

  it("rejects expired or revoked sessions for read", async () => {
    resolveSessionView.mockResolvedValue({
      row: null,
      view: { authenticated: false, expiredReason: "idle" },
      credentials: null,
    });
    const result = await requireSessionForAmbiguousRead();
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(401);
    }
  });

  it("clears legacy ciphertext on load and reports legacy invalidation", async () => {
    const key = Buffer.alloc(32, 9);
    const legacy = encryptAesGcm(JSON.stringify(sampleRecord), key);
    const row = sessionRow("sess-1", legacy);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const loaded = await loadAmbiguousWriteWithMeta("session-opaque");
    expect(loaded.record).toBeNull();
    expect(loaded.legacyRecoveryInvalidated).toBe(true);
    expect(casClearAmbiguousWriteCiphertextIfUnchanged).toHaveBeenCalledWith(
      "sess-1",
      legacy,
      null,
      null,
    );
  });

  it("does not report legacy invalidation when CAS cleanup loses a race", async () => {
    const key = Buffer.alloc(32, 9);
    const legacy = encryptAesGcm(JSON.stringify(sampleRecord), key);
    const row = sessionRow("sess-1", legacy);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    casClearAmbiguousWriteCiphertextIfUnchanged.mockResolvedValue(false);
    const replaced = encryptAmbiguousRecoveryCiphertext(sampleRecord, "sess-1");
    findAmbiguousWriteColumnsBySessionId.mockResolvedValue({
      ambiguousWriteSlotKey: "idem-key-12345678",
      ambiguousWriteRequestDigest: "digest-new",
      ambiguousWriteCiphertext: replaced,
    });
    const loaded = await loadAmbiguousWriteWithMeta("session-opaque");
    expect(loaded.legacyRecoveryInvalidated).toBe(false);
    expect(loaded.record?.frozen.idempotencyKey).toBe("idem-key-12345678");
  });

  it("loads v1 envelope snapshot for active session", async () => {
    const ciphertext = encryptAmbiguousRecoveryCiphertext(sampleRecord, "sess-1");
    const row = sessionRow("sess-1", ciphertext);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const record = await loadAmbiguousWriteForSession("session-opaque");
    expect(record?.frozen.idempotencyKey).toBe("idem-key-12345678");
  });

  it("persists session-bound envelope ciphertext", async () => {
    const row = sessionRow("sess-1", null);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const saved = await saveAmbiguousWriteForSession("session-opaque", "sess-1", sampleRecord);
    expect(saved).toBe(true);
    expect(casUpdateAmbiguousWriteCiphertext).toHaveBeenCalled();
    const ciphertext = casUpdateAmbiguousWriteCiphertext.mock.calls[0][3] as Buffer;
    expect(ciphertext[0]).toBe(0x01);
    expect(ciphertext[1]).toBe(0x01);
    expect(decryptAmbiguousCiphertext(ciphertext, "sess-1").status).toBe("ok");
  });

  it("returns 409 when reserveAndPersist conflicts on key", async () => {
    resolveSessionView.mockResolvedValue({
      row: sessionRow("sess-1", null),
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    reserveAndPersistAmbiguousWrite.mockResolvedValue({ outcome: "conflicted_key" });
    const result = await reservePreWriteRecoverySnapshot("session-opaque", sampleRecord);
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(409);
    }
  });

  it("returns generic no-store 503 when encryption key config is invalid", async () => {
    const envMod = await import("./env");
    const base = envMod.getBffServerConfig();
    vi.spyOn(envMod, "getBffServerConfig").mockReturnValue({
      ...base,
      sessionEncryptionKeyBase64: Buffer.alloc(8).toString("base64"),
    });
    resolveSessionView.mockResolvedValue({
      row: sessionRow("sess-1", null),
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const result = await reservePreWriteRecoverySnapshot("session-opaque", sampleRecord);
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(503);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
      const body = (await result.json()) as { code: string };
      expect(body.code).toBe("recovery_persist_failed");
    }
    expect(reserveAndPersistAmbiguousWrite).not.toHaveBeenCalled();
    vi.restoreAllMocks();
  });

  it("returns generic no-store 503 when persistence throws", async () => {
    resolveSessionView.mockResolvedValue({
      row: sessionRow("sess-1", null),
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    reserveAndPersistAmbiguousWrite.mockRejectedValue(new Error("connection refused"));
    const result = await reservePreWriteRecoverySnapshot("session-opaque", sampleRecord);
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(503);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
      const body = (await result.json()) as { code: string; error: string };
      expect(body.code).toBe("recovery_persist_failed");
      expect(body.error).toBe("Could not reserve recovery snapshot");
      expect(JSON.stringify(body)).not.toContain("connection");
    }
  });

  it("exposes unresolved legacy V16 slot without ciphertext on GET meta", async () => {
    const row = sessionRow("sess-1", null, "idem-key-12345678", null);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const loaded = await loadAmbiguousWriteWithMeta("session-opaque");
    expect(loaded.record).toBeNull();
    expect(loaded.unresolvedLegacySlot?.idempotencyKey).toBe("idem-key-12345678");
  });

  it("backfills digest for V16 slot with session-bound ciphertext", async () => {
    const ciphertext = encryptAmbiguousRecoveryCiphertext(sampleRecord, "sess-1");
    const row = sessionRow("sess-1", ciphertext, "idem-key-12345678", null);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    casBackfillAmbiguousWriteRequestDigest.mockResolvedValue(true);
    const loaded = await loadAmbiguousWriteWithMeta("session-opaque");
    expect(loaded.record?.frozen.idempotencyKey).toBe("idem-key-12345678");
    expect(casBackfillAmbiguousWriteRequestDigest).toHaveBeenCalledWith(
      "sess-1",
      "idem-key-12345678",
      financialWriteRequestDigest(sampleRecord),
    );
  });

  it("clears legacy V16 slot only when key matches and state is empty after CAS", async () => {
    const row = sessionRow("sess-1", null, "idem-key-12345678", null);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    casClearAmbiguousWriteLegacyV16Slot.mockResolvedValue(true);
    const cleared = await clearAmbiguousWriteForSession("session-opaque", "idem-key-12345678");
    expect(cleared).toBe(true);
    expect(casClearAmbiguousWriteLegacyV16Slot).toHaveBeenCalledWith("sess-1", "idem-key-12345678");
  });

  it("does not clear legacy slot when idempotency key mismatches", async () => {
    const row = sessionRow("sess-1", null, "idem-key-12345678", null);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const cleared = await clearAmbiguousWriteForSession("session-opaque", "other-key-12345678");
    expect(cleared).toBe(false);
    expect(casClearAmbiguousWriteLegacyV16Slot).not.toHaveBeenCalled();
  });

  it("returns false when client-ack CAS clear fails without unconditional wipe", async () => {
    const ciphertext = encryptAmbiguousRecoveryCiphertext(sampleRecord, "sess-1");
    const digest = financialWriteRequestDigest(sampleRecord);
    const row = sessionRow("sess-1", ciphertext, "idem-key-12345678", digest);
    resolveSessionView.mockResolvedValue({
      row,
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    casClearAmbiguousWriteState.mockResolvedValue(false);
    const cleared = await clearAmbiguousWriteForSession("session-opaque", "idem-key-12345678");
    expect(cleared).toBe(false);
    expect(casClearAmbiguousWriteLegacyV16Slot).not.toHaveBeenCalled();
  });

  it("returns false when definitive-release legacy CAS clear throws", async () => {
    findBffSessionByTokenHash.mockResolvedValue(sessionRow("sess-1", null, "idem-key-12345678"));
    casClearAmbiguousWriteLegacyV16Slot.mockRejectedValue(new Error("db"));
    const cleared = await releaseAmbiguousWriteAfterDefinitiveFailure(
      "session-opaque",
      "idem-key-12345678",
      "digest-a",
    );
    expect(cleared).toBe(false);
  });
});

describe("ambiguousWriteAad", () => {
  it("uses stable session purpose prefix", () => {
    expect(ambiguousWriteAad("abc").toString("utf8")).toBe("ambiguous-write-v1:abc");
  });
});