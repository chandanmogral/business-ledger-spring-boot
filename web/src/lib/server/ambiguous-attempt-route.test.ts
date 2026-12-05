import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const LEDGER_ID = "11111111-1111-4111-8111-111111111111";

const mocks = vi.hoisted(() => ({
  loadAmbiguousWriteForSession: vi.fn(),
  loadAmbiguousWriteWithMeta: vi.fn(),
  saveAmbiguousWriteForSession: vi.fn(),
  clearAmbiguousWriteForSession: vi.fn(),
  resolveSessionView: vi.fn(),
  findBffSessionByTokenHash: vi.fn(),
}));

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
  resolveSessionView: (...args: unknown[]) => mocks.resolveSessionView(...args),
  verifyCsrf: (_row: unknown, csrf: string | null) => csrf === "csrf-good",
}));

vi.mock("./bff-ambiguous-write", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-ambiguous-write")>();
  return {
    ...actual,
    loadAmbiguousWriteForSession: (...args: unknown[]) => mocks.loadAmbiguousWriteForSession(...args),
    loadAmbiguousWriteWithMeta: (...args: unknown[]) => mocks.loadAmbiguousWriteWithMeta(...args),
    saveAmbiguousWriteForSession: (...args: unknown[]) => mocks.saveAmbiguousWriteForSession(...args),
    clearAmbiguousWriteForSession: (...args: unknown[]) => mocks.clearAmbiguousWriteForSession(...args),
  };
});

vi.mock("./bff-session-repository", () => ({
  findBffSessionByTokenHash: (...args: unknown[]) => mocks.findBffSessionByTokenHash(...args),
  revokeBffSession: vi.fn(),
  updateBffSessionActivity: vi.fn(),
  tryAcquireRefreshLock: vi.fn().mockResolvedValue(true),
  releaseRefreshLock: vi.fn(),
  updateBffSessionCredentials: vi.fn(),
  insertBffSession: vi.fn(),
  findBffSessionByTokenHashForUpdate: vi.fn(),
}));

vi.mock("./http/bff-route", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./http/bff-route")>();
  return {
    ...actual,
    getSessionTokenOrNull: vi.fn().mockResolvedValue("session-opaque"),
  };
});

vi.mock("./spring-api", () => ({
  springAccessContext: vi.fn().mockResolvedValue({
    userId: "user-1",
    organizations: [
      {
        organizationId: "org-1",
        name: "Org",
        slug: "org",
        orgRole: "ORG_ADMIN",
        organizationCapabilities: ["write.ledger_entry"],
        capabilities: ["write.ledger_entry"],
        businesses: [],
      },
    ],
  }),
  springMe: vi.fn().mockResolvedValue({
    userId: "user-1",
    loginEmail: "user@example.com",
    displayName: "User",
    status: "ACTIVE",
  }),
  springRefresh: vi.fn(),
  springLogout: vi.fn(),
  SpringApiError: class SpringApiError extends Error {
    constructor(readonly status: number) {
      super("Authentication failed");
    }
  },
}));

import { GET, PUT, DELETE } from "@/app/api/bff/financial/ambiguous-attempt/route";
import { requireSessionForAmbiguousRead } from "./bff-ambiguous-write";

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

function sessionRow(): BffSessionRow {
  const created = new Date();
  const key = Buffer.alloc(32, 9);
  return {
    id: "sess-1",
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
    ambiguousWriteSlotKey: null,
    ambiguousWriteRequestDigest: null,
  };
}

function writeHeaders(idempotencyKey = "idem-key-12345678"): Record<string, string> {
  return {
    origin: "http://127.0.0.1:3000",
    "x-csrf-token": "csrf-good",
    "idempotency-key": idempotencyKey,
    "content-type": "application/json",
  };
}

describe("ambiguous-attempt route", () => {
  beforeEach(() => {
    mocks.findBffSessionByTokenHash.mockReset();
    mocks.findBffSessionByTokenHash.mockResolvedValue(sessionRow());
    mocks.resolveSessionView.mockResolvedValue({
      row: sessionRow(),
      view: { authenticated: true },
      credentials: {
        accessToken: "access-token",
        accessExpiresAt: new Date(Date.now() + 600_000).toISOString(),
        refreshToken: "refresh",
      },
    });
    mocks.loadAmbiguousWriteForSession.mockReset();
    mocks.loadAmbiguousWriteWithMeta.mockReset();
    mocks.saveAmbiguousWriteForSession.mockReset();
    mocks.clearAmbiguousWriteForSession.mockReset();
  });

  it("GET exposes unresolved legacy V16 slot without treating as empty", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: null,
      legacyRecoveryInvalidated: false,
      unresolvedLegacySlot: { idempotencyKey: "idem-key-12345678" },
    });
    const response = await GET();
    expect(response.status).toBe(200);
    const body = (await response.json()) as {
      record: null;
      unresolvedLegacySlot: { idempotencyKey: string };
      message: string;
    };
    expect(body.record).toBeNull();
    expect(body.unresolvedLegacySlot.idempotencyKey).toBe("idem-key-12345678");
    expect(body.message).toBeTruthy();
  });

  it("GET returns no-store and record", async () => {
    const record = baseRecord();
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({ record, legacyRecoveryInvalidated: false });
    const response = await GET();
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    const body = (await response.json()) as { record: AmbiguousWriteRecoveryRecord };
    expect(body.record.frozen.idempotencyKey).toBe("idem-key-12345678");
  });

  it("GET denies expired sessions", async () => {
    mocks.resolveSessionView.mockResolvedValue({
      row: null,
      view: { authenticated: false, expiredReason: "idle" },
      credentials: null,
    });
    const result = await requireSessionForAmbiguousRead();
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(401);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
    }
  });

  it("PUT rejects snapshot when legacy slot has no known request", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: null,
      legacyRecoveryInvalidated: false,
      unresolvedLegacySlot: { idempotencyKey: "idem-key-12345678" },
    });
    const response = await PUT(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "PUT",
        headers: writeHeaders(),
        body: JSON.stringify(baseRecord()),
      }),
    );
    expect(response.status).toBe(409);
    const body = (await response.json()) as { code: string };
    expect(body.code).toBe("unresolved_legacy_write");
    expect(mocks.saveAmbiguousWriteForSession).not.toHaveBeenCalled();
  });

  it("PUT rejects forged path", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({ record: null, legacyRecoveryInvalidated: false });
    const record = baseRecord({
      frozen: {
        ...baseRecord().frozen,
        path: "/api/bff/financial/admin/hack",
      },
    });
    const response = await PUT(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "PUT",
        headers: writeHeaders(),
        body: JSON.stringify(record),
      }),
    );
    expect(response.status).toBe(400);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(mocks.saveAmbiguousWriteForSession).not.toHaveBeenCalled();
  });

  it("PUT rejects same key with different body", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({ record: null, legacyRecoveryInvalidated: false });
    mocks.loadAmbiguousWriteForSession.mockResolvedValue(baseRecord());
    const incoming = baseRecord({
      frozen: {
        ...baseRecord().frozen,
        serializedBody: JSON.stringify({
          eventType: "INVOICE",
          amountPaise: "999",
          entryDate: "2025-01-01",
          description: "Changed",
        }),
      },
    });
    const response = await PUT(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "PUT",
        headers: writeHeaders(),
        body: JSON.stringify(incoming),
      }),
    );
    expect(response.status).toBe(409);
    expect(mocks.saveAmbiguousWriteForSession).not.toHaveBeenCalled();
  });

  it("PUT allows taint-only update", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({ record: null, legacyRecoveryInvalidated: false });
    mocks.loadAmbiguousWriteForSession.mockResolvedValue(baseRecord());
    mocks.saveAmbiguousWriteForSession.mockResolvedValue(true);
    const incoming = baseRecord({ formTaintedAfterAmbiguous: true });
    const response = await PUT(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "PUT",
        headers: writeHeaders(),
        body: JSON.stringify(incoming),
      }),
    );
    expect(response.status).toBe(200);
    expect(mocks.saveAmbiguousWriteForSession).toHaveBeenCalled();
  });

  it("PUT returns 503 when persistence fails", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({ record: null, legacyRecoveryInvalidated: false });
    mocks.loadAmbiguousWriteForSession.mockResolvedValue(null);
    mocks.saveAmbiguousWriteForSession.mockResolvedValue(false);
    const response = await PUT(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "PUT",
        headers: writeHeaders(),
        body: JSON.stringify(baseRecord()),
      }),
    );
    expect(response.status).toBe(503);
  });

  it("DELETE rejects wrong idempotency key for legacy slot without snapshot", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: null,
      legacyRecoveryInvalidated: false,
      unresolvedLegacySlot: { idempotencyKey: "idem-key-12345678" },
    });
    const response = await DELETE(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "DELETE",
        headers: writeHeaders("other-key-12345678"),
      }),
    );
    expect(response.status).toBe(409);
    expect(mocks.clearAmbiguousWriteForSession).not.toHaveBeenCalled();
  });

  it("DELETE clears legacy slot with matching abandon key path", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: null,
      legacyRecoveryInvalidated: false,
      unresolvedLegacySlot: { idempotencyKey: "idem-key-12345678" },
    });
    mocks.clearAmbiguousWriteForSession.mockResolvedValue(true);
    const response = await DELETE(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "DELETE",
        headers: writeHeaders("abandon-org-1-00000001"),
      }),
    );
    expect(response.status).toBe(200);
    expect(mocks.clearAmbiguousWriteForSession).toHaveBeenCalledWith("session-opaque", "idem-key-12345678");
  });

  it("DELETE rejects wrong idempotency key when snapshot exists", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: baseRecord(),
      legacyRecoveryInvalidated: false,
    });
    const response = await DELETE(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "DELETE",
        headers: writeHeaders("other-key-12345678"),
      }),
    );
    expect(response.status).toBe(409);
    expect(mocks.clearAmbiguousWriteForSession).not.toHaveBeenCalled();
  });

  it("DELETE allows abandon maintenance key", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: baseRecord(),
      legacyRecoveryInvalidated: false,
    });
    mocks.clearAmbiguousWriteForSession.mockResolvedValue(true);
    const response = await DELETE(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "DELETE",
        headers: writeHeaders("abandon-org-1-00000001"),
      }),
    );
    expect(response.status).toBe(200);
    expect(mocks.clearAmbiguousWriteForSession).toHaveBeenCalled();
  });

  it("DELETE returns no-store 503 when CAS clear fails", async () => {
    mocks.loadAmbiguousWriteWithMeta.mockResolvedValue({
      record: baseRecord(),
      legacyRecoveryInvalidated: false,
    });
    mocks.clearAmbiguousWriteForSession.mockResolvedValue(false);
    const response = await DELETE(
      new Request("http://127.0.0.1:3000/api/bff/financial/ambiguous-attempt?org=org-1", {
        method: "DELETE",
        headers: writeHeaders(),
      }),
    );
    expect(response.status).toBe(503);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    const body = (await response.json()) as { code: string };
    expect(body.code).toBe("recovery_clear_failed");
  });
});