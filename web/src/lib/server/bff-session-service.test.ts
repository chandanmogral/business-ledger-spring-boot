import { describe, expect, it, vi, beforeEach } from "vitest";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import { encryptAesGcm, sha256 } from "./crypto";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");

vi.mock("./env", () => ({
  getBffServerConfig: () => ({
    sessionEncryptionKeyBase64: TEST_KEY,
    sessionEncryptionKeyId: "v1",
    webOrigins: ["http://127.0.0.1:3000"],
    springApiBaseUrl: "http://127.0.0.1:8080",
    databaseUrl: "postgres://local/test",
    cookieSecure: false,
    nodeEnv: "test",
  }),
}));

const findBffSessionByTokenHash = vi.fn();
const revokeBffSession = vi.fn();
const springMe = vi.fn();

const findBffSessionByTokenHashForUpdate = vi.fn();

vi.mock("./bff-session-repository", () => ({
  findBffSessionByTokenHash: (...args: unknown[]) => findBffSessionByTokenHash(...args),
  findBffSessionByTokenHashForUpdate: (...args: unknown[]) => findBffSessionByTokenHashForUpdate(...args),
  revokeBffSession: (...args: unknown[]) => revokeBffSession(...args),
  updateBffSessionActivity: vi.fn(),
  tryAcquireRefreshLock: vi.fn().mockResolvedValue(true),
  releaseRefreshLock: vi.fn(),
  updateBffSessionCredentials: vi.fn(),
  insertBffSession: vi.fn(),
}));

vi.mock("./spring-api", () => ({
  springMe: (...args: unknown[]) => springMe(...args),
  springRefresh: vi.fn(),
  springLogout: vi.fn(),
  SpringApiError: class SpringApiError extends Error {
    constructor(readonly status: number) {
      super("Authentication failed");
    }
  },
}));

import type { BffSessionRow } from "./bff-session-repository";
import { resolveSessionView, verifyCsrf } from "./bff-session-service";

function makeRow(overrides: Partial<BffSessionRow> & { credentialPlain?: string }): BffSessionRow {
  const created = new Date("2026-01-01T12:00:00Z");
  const key = Buffer.alloc(32, 9);
  const creds = overrides.credentialPlain ?? JSON.stringify({
    accessToken: "access",
    accessExpiresAt: new Date(Date.now() + 600_000).toISOString(),
    refreshToken: "refresh",
  });
  const { credentialPlain, ...rest } = overrides;
  void credentialPlain;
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
    ...rest,
  };
}

describe("verifyCsrf", () => {
  it("matches hashed CSRF token", () => {
    const row = makeRow({});
    expect(verifyCsrf(row, "csrf-good")).toBe(true);
    expect(verifyCsrf(row, "bad")).toBe(false);
    expect(verifyCsrf(row, null)).toBe(false);
  });
});

describe("resolveSessionView", () => {
  beforeEach(() => {
    findBffSessionByTokenHash.mockReset();
    revokeBffSession.mockReset();
    springMe.mockReset();
  });

  it("returns unauthenticated when cookie session is unknown", async () => {
    findBffSessionByTokenHash.mockResolvedValue(null);
    const result = await resolveSessionView("opaque", false);
    expect(result.view).toEqual({ authenticated: false });
  });

  it("revokes and reports idle expiry", async () => {
    const created = new Date("2026-01-01T12:00:00Z");
    findBffSessionByTokenHash.mockResolvedValue(
      makeRow({
        idleExpiresAt: new Date("2026-01-01T12:31:00Z"),
        absoluteExpiresAt: absoluteExpiresAt(created),
      }),
    );
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-01-01T12:40:00Z"));
    const result = await resolveSessionView("opaque", false);
    vi.useRealTimers();
    expect(revokeBffSession).toHaveBeenCalledWith("sess-1");
    expect(result.view).toEqual({ authenticated: false, expiredReason: "idle" });
  });

  it("reports absolute expiry even if idle window was extended", async () => {
    const created = new Date("2026-01-01T12:00:00Z");
    findBffSessionByTokenHash.mockResolvedValue(
      makeRow({
        idleExpiresAt: new Date("2026-01-02T08:00:00Z"),
        absoluteExpiresAt: absoluteExpiresAt(created),
      }),
    );
    vi.useFakeTimers();
    vi.setSystemTime(new Date("2026-01-02T13:00:00Z"));
    const result = await resolveSessionView("opaque", false);
    vi.useRealTimers();
    expect(result.view).toEqual({ authenticated: false, expiredReason: "absolute" });
  });

  it("never returns backend tokens in the view", async () => {
    const created = new Date();
    const row = makeRow({
      createdAt: created,
      idleExpiresAt: idleExpiresAt(created),
      absoluteExpiresAt: absoluteExpiresAt(created),
    });
    findBffSessionByTokenHash.mockImplementation(async () => row);
    findBffSessionByTokenHashForUpdate.mockResolvedValue(row);
    springMe.mockResolvedValue({
      userId: "user-1",
      loginEmail: "u@example.com",
      displayName: "User",
      status: "ACTIVE",
      organizations: [],
    });
    const { view, credentials } = await resolveSessionView("opaque", false);
    expect(credentials?.accessToken).toBe("access");
    expect(JSON.stringify(view)).not.toMatch(/refreshToken|accessToken/);
  });
});