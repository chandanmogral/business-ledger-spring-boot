import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");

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

const findBffSessionByTokenHash = vi.fn();

const getBlockingAmbiguousWriteKey = vi.fn().mockResolvedValue(null);

vi.mock("./bff-ambiguous-write", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-ambiguous-write")>();
  return {
    ...actual,
    getBlockingAmbiguousWriteKey: (...args: unknown[]) => getBlockingAmbiguousWriteKey(...args),
  };
});

vi.mock("./bff-session-repository", () => ({
  findBffSessionByTokenHash: (...args: unknown[]) => findBffSessionByTokenHash(...args),
  findBffSessionByTokenHashForUpdate: vi.fn(),
  revokeBffSession: vi.fn(),
  updateBffSessionActivity: vi.fn(),
  tryAcquireRefreshLock: vi.fn().mockResolvedValue(true),
  releaseRefreshLock: vi.fn(),
  updateBffSessionCredentials: vi.fn(),
  insertBffSession: vi.fn(),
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

import { requireBffFinancialWrite } from "./bff-financial-write";

function sessionRow(): BffSessionRow {
  const created = new Date();
  const key = Buffer.alloc(32, 9);
  const creds = JSON.stringify({
    accessToken: "access-token",
    accessExpiresAt: new Date(Date.now() + 600_000).toISOString(),
    refreshToken: "refresh",
  });
  return {
    id: "sess-1",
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

function writeRequest(overrides?: {
  origin?: string | null;
  csrf?: string | null;
  idempotency?: string;
}): Request {
  const headers: Record<string, string> = {
    "content-type": "application/json",
  };
  if (overrides?.origin === null) {
    // omit Origin header
  } else if (overrides?.origin !== undefined) {
    headers.origin = overrides.origin;
  } else {
    headers.origin = "http://127.0.0.1:3000";
  }
  if (overrides?.csrf === null) {
    // omit CSRF header
  } else if (overrides?.csrf !== undefined) {
    headers["x-csrf-token"] = overrides.csrf;
  } else {
    headers["x-csrf-token"] = "csrf-good";
  }
  if (overrides?.idempotency !== undefined) {
    headers["idempotency-key"] = overrides.idempotency;
  } else {
    headers["idempotency-key"] = "12345678-key";
  }
  return new Request("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
    method: "POST",
    headers,
    body: "{}",
  });
}

describe("requireBffFinancialWrite", () => {
  beforeEach(() => {
    findBffSessionByTokenHash.mockReset();
    findBffSessionByTokenHash.mockResolvedValue(sessionRow());
    getBlockingAmbiguousWriteKey.mockReset();
    getBlockingAmbiguousWriteKey.mockResolvedValue(null);
  });

  it("rejects disallowed Origin", async () => {
    const result = await requireBffFinancialWrite(writeRequest({ origin: "http://evil.test" }));
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(403);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
    }
  });

  it("rejects missing Origin header", async () => {
    const result = await requireBffFinancialWrite(writeRequest({ origin: null }));
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(403);
    }
  });

  it("rejects invalid CSRF token", async () => {
    const result = await requireBffFinancialWrite(writeRequest({ csrf: "bad" }));
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(403);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
    }
  });

  it("rejects absent X-CSRF-Token header", async () => {
    const result = await requireBffFinancialWrite(writeRequest({ csrf: null }));
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(403);
    }
  });

  it("rejects malformed idempotency key", async () => {
    const result = await requireBffFinancialWrite(writeRequest({ idempotency: "short" }));
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(400);
      expect(result.headers.get("Cache-Control")).toBe("no-store");
    }
  });

  it("returns write context for valid same-origin session request", async () => {
    const result = await requireBffFinancialWrite(writeRequest());
    expect(result).not.toBeInstanceOf(Response);
    if (!(result instanceof Response)) {
      expect(result.accessToken).toBe("access-token");
      expect(result.idempotencyKey).toBe("12345678-key");
      expect(result.scope.organizationId).toBe("org-1");
    }
  });

  it("rejects a different write while an uncertain snapshot is open", async () => {
    getBlockingAmbiguousWriteKey.mockResolvedValue("frozen-key-12345678");
    const result = await requireBffFinancialWrite(writeRequest({ idempotency: "other-key-12345678" }));
    expect(result).toBeInstanceOf(Response);
    if (result instanceof Response) {
      expect(result.status).toBe(409);
      const body = (await result.json()) as { code: string };
      expect(body.code).toBe("unresolved_write_attempt");
    }
  });

  it("allows retry with the frozen idempotency key", async () => {
    const frozenKey = "frozen-key-12345678";
    getBlockingAmbiguousWriteKey.mockResolvedValue(frozenKey);
    const result = await requireBffFinancialWrite(writeRequest({ idempotency: frozenKey }));
    expect(result).not.toBeInstanceOf(Response);
  });
});