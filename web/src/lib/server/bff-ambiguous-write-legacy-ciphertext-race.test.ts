import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const resolveSessionView = vi.fn();

type AmbiguousColumns = {
  slotKey: string | null;
  digest: string | null;
  ciphertext: Buffer | null;
};

const liveColumns = new Map<string, AmbiguousColumns>();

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
    casClearAmbiguousWriteCiphertextIfUnchanged: async (
      sessionId: string,
      expectedCiphertext: Buffer,
      expectedSlotKey: string | null,
      expectedRequestDigest: string | null,
    ) => {
      const state = liveColumns.get(sessionId);
      if (!state) {
        return false;
      }
      if (state.ciphertext == null || !state.ciphertext.equals(expectedCiphertext)) {
        return false;
      }
      if ((state.slotKey ?? null) !== (expectedSlotKey ?? null)) {
        return false;
      }
      if ((state.digest ?? null) !== (expectedRequestDigest ?? null)) {
        return false;
      }
      state.ciphertext = null;
      return true;
    },
    findAmbiguousWriteColumnsBySessionId: async (sessionId: string) => {
      const state = liveColumns.get(sessionId);
      if (!state) {
        return null;
      }
      return {
        ambiguousWriteSlotKey: state.slotKey,
        ambiguousWriteRequestDigest: state.digest,
        ambiguousWriteCiphertext: state.ciphertext,
      };
    },
    casBackfillAmbiguousWriteRequestDigest: vi.fn().mockResolvedValue(true),
  };
});

import {
  encryptAmbiguousRecoveryCiphertext,
  loadAmbiguousWriteWithMeta,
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

function sessionRow(sessionId: string, columns: AmbiguousColumns): BffSessionRow {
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
    ambiguousWriteCiphertext: columns.ciphertext,
    ambiguousWriteSlotKey: columns.slotKey,
    ambiguousWriteRequestDigest: columns.digest,
  };
}

describe("legacy unbound ciphertext CAS cleanup", () => {
  const sessionId = "sess-race";

  beforeEach(() => {
    liveColumns.clear();
    resolveSessionView.mockReset();
  });

  it("clears unchanged unbound ciphertext while preserving slot and digest", async () => {
    const legacyKey = Buffer.alloc(32, 9);
    const legacy = encryptAesGcm(JSON.stringify(sampleRecord), legacyKey);
    const columns: AmbiguousColumns = {
      slotKey: "idem-key-12345678",
      digest: null,
      ciphertext: legacy,
    };
    liveColumns.set(sessionId, { ...columns });
    resolveSessionView.mockResolvedValue({
      row: sessionRow(sessionId, columns),
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const loaded = await loadAmbiguousWriteWithMeta("session-opaque");
    const state = liveColumns.get(sessionId)!;
    expect(loaded.legacyRecoveryInvalidated).toBe(true);
    expect(state.ciphertext).toBeNull();
    expect(state.slotKey).toBe("idem-key-12345678");
    expect(state.digest).toBeNull();
    expect(loaded.record).toBeNull();
  });

  it("does not erase a newer reservation when cleanup CAS loses the race", async () => {
    const legacyKey = Buffer.alloc(32, 9);
    const legacy = encryptAesGcm(JSON.stringify(sampleRecord), legacyKey);
    const reserved = encryptAmbiguousRecoveryCiphertext(sampleRecord, sessionId);
    const staleRead: AmbiguousColumns = {
      slotKey: "idem-key-12345678",
      digest: null,
      ciphertext: legacy,
    };
    liveColumns.set(sessionId, {
      slotKey: "idem-key-12345678",
      digest: "digest-live",
      ciphertext: reserved,
    });
    resolveSessionView.mockResolvedValue({
      row: sessionRow(sessionId, staleRead),
      view: { authenticated: true },
      credentials: { accessToken: "t", accessExpiresAt: "", refreshToken: "r" },
    });
    const loaded = await loadAmbiguousWriteWithMeta("session-opaque");
    const state = liveColumns.get(sessionId)!;
    expect(loaded.legacyRecoveryInvalidated).toBe(false);
    expect(state.ciphertext?.equals(reserved)).toBe(true);
    expect(state.digest).toBe("digest-live");
    expect(loaded.record?.frozen.idempotencyKey).toBe("idem-key-12345678");
  });
});