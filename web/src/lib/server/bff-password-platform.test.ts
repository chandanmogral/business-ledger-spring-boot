import { beforeEach, describe, expect, it, vi } from "vitest";
import { sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";

const findBffSessionByTokenHash = vi.fn();
const getSessionTokenOrNull = vi.fn();
const createBffSessionAfterPasskey = vi.fn();
const resolveSessionView = vi.fn();
const replaceBffSessionCredentials = vi.fn();
const springPasswordLogin = vi.fn();
const springMe = vi.fn();
const springPasswordChange = vi.fn();
const springPlatformOrganizations = vi.fn();
const springPlatformCreateOrganization = vi.fn();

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

vi.mock("./bff-session-repository", () => ({
  findBffSessionByTokenHash: (...args: unknown[]) => findBffSessionByTokenHash(...args),
}));

vi.mock("./http/bff-route", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./http/bff-route")>();
  return {
    ...actual,
    getSessionTokenOrNull: (...args: unknown[]) => getSessionTokenOrNull(...args),
  };
});

vi.mock("./bff-session-service", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-session-service")>();
  return {
    ...actual,
    createBffSessionAfterPasskey: (...args: unknown[]) => createBffSessionAfterPasskey(...args),
    resolveSessionView: (...args: unknown[]) => resolveSessionView(...args),
    replaceBffSessionCredentials: (...args: unknown[]) => replaceBffSessionCredentials(...args),
  };
});

vi.mock("./spring-api", () => ({
  springPasswordLogin: (...args: unknown[]) => springPasswordLogin(...args),
  springMe: (...args: unknown[]) => springMe(...args),
  springPasswordChange: (...args: unknown[]) => springPasswordChange(...args),
  springPlatformOrganizations: (...args: unknown[]) => springPlatformOrganizations(...args),
  springPlatformCreateOrganization: (...args: unknown[]) => springPlatformCreateOrganization(...args),
  SpringApiError: class SpringApiError extends Error {
    constructor(readonly status: number) {
      super("failed");
    }
  },
}));

import { POST as passwordLogin } from "@/app/api/bff/auth/password/login/route";
import { POST as passwordChange } from "@/app/api/bff/auth/password/change/route";
import { GET as listOrganizations, POST as createOrganization } from "@/app/api/bff/platform/organizations/route";

function sessionRow(): BffSessionRow {
  const created = new Date();
  return {
    id: "sess-1",
    userId: "user-1",
    backendRefreshFamilyId: "fam-1",
    credentialCiphertext: Buffer.from("ciphertext"),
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

beforeEach(() => {
  vi.clearAllMocks();
  getSessionTokenOrNull.mockResolvedValue("opaque-cookie");
  findBffSessionByTokenHash.mockResolvedValue(sessionRow());
  resolveSessionView.mockResolvedValue({
    view: { authenticated: true, realm: "platform", passwordChangeRequired: false },
    row: sessionRow(),
    credentials: { accessToken: "spring-access", accessExpiresAt: "", refreshToken: "spring-refresh", realm: "platform" },
  });
  createBffSessionAfterPasskey.mockResolvedValue({
    sessionToken: "opaque-session",
    csrfToken: "csrf-issued",
    absoluteExpiresAt: "2026-01-02T00:00:00.000Z",
    idleExpiresAt: "2026-01-01T00:30:00.000Z",
  });
  springMe.mockResolvedValue({
    userId: "user-1",
    loginEmail: "admin@example.test",
    displayName: "Admin",
    status: "ACTIVE",
  });
});

describe("password login BFF", () => {
  it("stores Spring tokens only in the encrypted session and returns the opaque cookie", async () => {
    springPasswordLogin.mockResolvedValue({
      accessToken: "spring-access-secret",
      accessExpiresAt: "2026-01-01T00:15:00.000Z",
      refreshToken: "spring-refresh-secret",
      refreshExpiresAt: "2026-01-02T00:00:00.000Z",
      refreshTokenFamilyId: "family-1",
      passwordChangeRequired: true,
      realm: "platform",
    });
    const response = await passwordLogin(
      new Request("http://127.0.0.1:3000/api/bff/auth/password/login", {
        method: "POST",
        headers: { origin: "http://127.0.0.1:3000", "content-type": "application/json" },
        body: JSON.stringify({ username: "admin", organizationSlug: "loctell", password: "secret-value" }),
      }),
    );
    const body = await response.json();
    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(response.headers.get("set-cookie")).toContain("HttpOnly");
    expect(JSON.stringify(body)).not.toContain("spring-access-secret");
    expect(JSON.stringify(body)).not.toContain("spring-refresh-secret");
    expect(JSON.stringify(body)).not.toContain("secret-value");
    expect(body).toMatchObject({ authenticated: true, passwordChangeRequired: true, realm: "platform", csrfToken: "csrf-issued" });
    expect(createBffSessionAfterPasskey).toHaveBeenCalledWith(
      expect.anything(),
      expect.objectContaining({ accessToken: "spring-access-secret" }),
      { passwordChangeRequired: true, realm: "platform" },
    );
  });

  it("rejects a foreign origin and a failed login without revealing the account", async () => {
    const foreign = await passwordLogin(
      new Request("http://127.0.0.1:3000/api/bff/auth/password/login", {
        method: "POST",
        headers: { origin: "https://evil.example", "content-type": "application/json" },
        body: JSON.stringify({ username: "admin", organizationSlug: "loctell", password: "x" }),
      }),
    );
    expect(foreign.status).toBe(403);
    springPasswordLogin.mockRejectedValue(Object.assign(new Error("no"), { status: 401 }));
    const { SpringApiError } = await import("./spring-api");
    springPasswordLogin.mockRejectedValue(new SpringApiError(401));
    const failed = await passwordLogin(
      new Request("http://127.0.0.1:3000/api/bff/auth/password/login", {
        method: "POST",
        headers: { origin: "http://127.0.0.1:3000", "content-type": "application/json" },
        body: JSON.stringify({ username: "missing", organizationSlug: "missing", password: "x" }),
      }),
    );
    expect(failed.status).toBe(401);
    expect(await failed.json()).toEqual({ error: "Authentication failed" });
  });
});

describe("password change and platform BFF", () => {
  it("requires origin and CSRF, then replaces encrypted credentials without returning tokens", async () => {
    const missingCsrf = await passwordChange(
      new Request("http://127.0.0.1:3000/api/bff/auth/password/change", {
        method: "POST",
        headers: { origin: "http://127.0.0.1:3000", "content-type": "application/json" },
        body: JSON.stringify({ currentPassword: "old", newPassword: "replacement-password" }),
      }),
    );
    expect(missingCsrf.status).toBe(403);
    springPasswordChange.mockResolvedValue({
      accessToken: "next-access",
      refreshToken: "next-refresh",
      accessExpiresAt: "2026-01-01T00:15:00.000Z",
    });
    const response = await passwordChange(
      new Request("http://127.0.0.1:3000/api/bff/auth/password/change", {
        method: "POST",
        headers: {
          origin: "http://127.0.0.1:3000",
          "content-type": "application/json",
          "x-csrf-token": "csrf-good",
        },
        body: JSON.stringify({ currentPassword: "old-password", newPassword: "replacement-password" }),
      }),
    );
    const body = await response.json();
    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(JSON.stringify(body)).not.toContain("next-access");
    expect(JSON.stringify(body)).not.toContain("old-password");
    expect(replaceBffSessionCredentials).toHaveBeenCalled();
  });

  it("blocks a tenant session and forwards only organization metadata fields", async () => {
    resolveSessionView.mockResolvedValueOnce({
      view: { authenticated: true, realm: "tenant" },
      row: sessionRow(),
      credentials: { accessToken: "tenant-access", accessExpiresAt: "", refreshToken: "r" },
    });
    const denied = await listOrganizations(new Request("http://127.0.0.1:3000/api/bff/platform/organizations"));
    expect(denied.status).toBe(403);
    expect(springPlatformOrganizations).not.toHaveBeenCalled();

    const extra = await createOrganization(
      new Request("http://127.0.0.1:3000/api/bff/platform/organizations", {
        method: "POST",
        headers: {
          origin: "http://127.0.0.1:3000",
          "content-type": "application/json",
          "x-csrf-token": "csrf-good",
        },
        body: JSON.stringify({ name: "North", slug: "north", adminEmail: "a@example.test", adminDisplayName: "Ada", ledgerId: "nope" }),
      }),
    );
    expect(extra.status).toBe(400);
    expect(springPlatformCreateOrganization).not.toHaveBeenCalled();

    springPlatformCreateOrganization.mockResolvedValue({
      id: "org-1",
      name: "North",
      slug: "north",
      status: "ACTIVE",
      acceptancePath: "/invite/accept#t=once",
    });
    const created = await createOrganization(
      new Request("http://127.0.0.1:3000/api/bff/platform/organizations", {
        method: "POST",
        headers: {
          origin: "http://127.0.0.1:3000",
          "content-type": "application/json",
          "x-csrf-token": "csrf-good",
        },
        body: JSON.stringify({ name: "North", slug: "north", adminEmail: "a@example.test", adminDisplayName: "Ada" }),
      }),
    );
    expect(created.status).toBe(200);
    expect(created.headers.get("cache-control")).toBe("no-store");
    expect(await created.json()).toMatchObject({ acceptancePath: "/invite/accept#t=once" });
    expect(springPlatformCreateOrganization).toHaveBeenCalledWith("spring-access", {
      name: "North",
      slug: "north",
      adminEmail: "a@example.test",
      adminDisplayName: "Ada",
    });
  });
});
