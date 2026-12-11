import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const BUSINESS_ID = "22222222-2222-4222-8222-222222222222";
const findBffSessionByTokenHash = vi.fn();
const getSessionTokenOrNull = vi.fn();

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
    resolveSessionView: vi.fn().mockResolvedValue({
      view: { authenticated: true },
      row: null,
      credentials: { accessToken: "access-token", accessExpiresAt: "", refreshToken: "r" },
    }),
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
        organizationCapabilities: ["admin.organization", "admin.business", "admin.invitations"],
        capabilities: ["admin.organization"],
        businesses: [
          {
            businessId: "22222222-2222-4222-8222-222222222222",
            name: "Shop",
            capabilities: ["admin.business"],
          },
        ],
      },
    ],
  }),
  springMe: vi.fn(),
  springRefresh: vi.fn(),
  springLogout: vi.fn(),
  SpringApiError: class SpringApiError extends Error {
    constructor(readonly status: number) {
      super("Authentication failed");
    }
  },
}));

import { POST as createAccount } from "@/app/api/bff/admin/accounts/route";
import { POST as createBusiness } from "@/app/api/bff/admin/businesses/route";
import { POST as createLedger } from "@/app/api/bff/admin/ledgers/route";
import { springAccessContext } from "./spring-api";
import { PUT as replaceLedgerAccess } from "@/app/api/bff/admin/users/[userId]/assignments/[businessId]/ledgers/route";
import { POST as assignUser } from "@/app/api/bff/admin/businesses/[businessId]/assignments/route";
import { GET as listUsers, POST as createUser } from "@/app/api/bff/admin/users/route";

function sessionRow(): BffSessionRow {
  const created = new Date();
  const key = Buffer.alloc(32, 9);
  return {
    id: "sess-1",
    userId: "user-1",
    backendRefreshFamilyId: "fam-1",
    credentialCiphertext: encryptAesGcm("{}", key),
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

function requestFor(path: string, body: unknown, headers: Record<string, string> = {}): Request {
  return new Request(`http://127.0.0.1:3000${path}?org=org-1`, {
    method: "POST",
    headers: {
      origin: "http://127.0.0.1:3000",
      "x-csrf-token": "csrf-good",
      "idempotency-key": "admin-key-12345678",
      "content-type": "application/json",
      ...headers,
    },
    body: JSON.stringify(body),
  });
}

describe("admin BFF create routes", () => {
  beforeEach(() => {
    findBffSessionByTokenHash.mockReset();
    findBffSessionByTokenHash.mockResolvedValue(sessionRow());
    getSessionTokenOrNull.mockReset();
    getSessionTokenOrNull.mockResolvedValue("session-opaque");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(JSON.stringify({ businessId: BUSINESS_ID, invitationToken: "once" }), { status: 200 })),
    );
  });

  it("blocks a disallowed origin before Spring", async () => {
    const response = await createBusiness(requestFor("/api/bff/admin/businesses", { name: "Shop" }, { origin: "https://evil.example" }));
    expect(response.status).toBe(403);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(fetch).not.toHaveBeenCalled();
  });

  it("blocks a missing CSRF token before Spring", async () => {
    const headers = { "x-csrf-token": "" };
    const response = await createBusiness(requestFor("/api/bff/admin/businesses", { name: "Shop" }, headers));
    expect(response.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("rejects a missing session", async () => {
    getSessionTokenOrNull.mockResolvedValue(null);
    const response = await createBusiness(requestFor("/api/bff/admin/businesses", { name: "Shop" }));
    expect(response.status).toBe(401);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("requires and forwards a stable idempotency key for business create", async () => {
    const missing = await createBusiness(
      requestFor("/api/bff/admin/businesses", { name: "Shop" }, { "idempotency-key": "" }),
    );
    expect(missing.status).toBe(400);
    expect(fetch).not.toHaveBeenCalled();
    const response = await createBusiness(requestFor("/api/bff/admin/businesses", { name: "Shop" }));
    expect(response.status).toBe(200);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    const init = (fetch as ReturnType<typeof vi.fn>).mock.calls[0]?.[1] as RequestInit;
    expect((init.headers as Record<string, string>)["Idempotency-Key"]).toBe("admin-key-12345678");
  });

  it("does not call Spring for a ledger business outside the caller scope", async () => {
    const response = await createLedger(
      requestFor("/api/bff/admin/ledgers", { businessId: "33333333-3333-4333-8333-333333333333", displayName: "L" }),
    );
    expect(response.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("forwards the ledger idempotency key when the business is in scope", async () => {
    const response = await createLedger(
      requestFor("/api/bff/admin/ledgers", { businessId: BUSINESS_ID, displayName: "L" }),
    );
    expect(response.status).toBe(200);
    const init = (fetch as ReturnType<typeof vi.fn>).mock.calls[0]?.[1] as RequestInit;
    expect((init.headers as Record<string, string>)["Idempotency-Key"]).toBe("admin-key-12345678");
  });

  it("forwards ledger access changes with PUT and the idempotency key", async () => {
    const path = `/api/bff/admin/users/user-2/assignments/${BUSINESS_ID}/ledgers`;
    const params = { params: Promise.resolve({ userId: "user-2", businessId: BUSINESS_ID }) };
    const response = await replaceLedgerAccess(requestFor(path, { allLedgers: true }), params);
    expect(response.status).toBe(200);
    const [url, init] = (fetch as ReturnType<typeof vi.fn>).mock.calls[0] as [string, RequestInit];
    expect(url).toBe(`http://127.0.0.1:8080/api/v1/organizations/org-1/users/user-2/assignments/${BUSINESS_ID}/ledgers`);
    expect(init.method).toBe("PUT");
    expect(JSON.parse(String(init.body))).toEqual({ allLedgers: true });
    expect((init.headers as Record<string, string>)["Idempotency-Key"]).toBe("admin-key-12345678");
  });

  it("rejects ledger access changes for a business outside the caller scope or with extra fields", async () => {
    const other = "33333333-3333-4333-8333-333333333333";
    const outside = await replaceLedgerAccess(
      requestFor(`/api/bff/admin/users/user-2/assignments/${other}/ledgers`, { ledgerIds: ["l-1"] }),
      { params: Promise.resolve({ userId: "user-2", businessId: other }) },
    );
    expect(outside.status).toBe(403);
    const extra = await replaceLedgerAccess(
      requestFor(`/api/bff/admin/users/user-2/assignments/${BUSINESS_ID}/ledgers`, { ledgerIds: ["l-1"], role: "X" }),
      { params: Promise.resolve({ userId: "user-2", businessId: BUSINESS_ID }) },
    );
    expect(extra.status).toBe(400);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("rejects account create without a session, a valid origin, or CSRF", async () => {
    const badOrigin = await createAccount(
      requestFor("/api/bff/admin/accounts", { code: "1000", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT" }, { origin: "https://evil.example" }),
    );
    expect(badOrigin.status).toBe(403);
    expect(badOrigin.headers.get("Cache-Control")).toBe("no-store");
    expect(fetch).not.toHaveBeenCalled();

    const missingCsrf = await createAccount(
      requestFor("/api/bff/admin/accounts", { code: "1000", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT" }, { "x-csrf-token": "" }),
    );
    expect(missingCsrf.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();

    getSessionTokenOrNull.mockResolvedValue(null);
    const missingSession = await createAccount(
      requestFor("/api/bff/admin/accounts", { code: "1000", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT" }),
    );
    expect(missingSession.status).toBe(401);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("does not let a non-org-admin create an account", async () => {
    vi.mocked(springAccessContext).mockResolvedValueOnce({
      userId: "user-1",
      organizations: [
        {
          organizationId: "org-1",
          name: "Org",
          slug: "org",
          orgRole: "MEMBER",
          organizationCapabilities: [],
          capabilities: [],
          businesses: [
            {
              businessId: BUSINESS_ID,
              name: "Shop",
              status: "ACTIVE",
              businessRole: "BUSINESS_ADMIN",
              capabilities: ["admin.business"],
            },
          ],
        },
      ],
    });
    const response = await createAccount(
      requestFor("/api/bff/admin/accounts", { code: "1000", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT" }),
    );
    expect(response.status).toBe(403);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(await response.json()).toEqual({ error: "Forbidden" });
    expect(fetch).not.toHaveBeenCalled();
  });

  it("rejects an invalid account body before Spring and forwards only documented fields", async () => {
    const invalid = await createAccount(
      requestFor("/api/bff/admin/accounts", { code: "4000", name: "Sales", accountType: "REVENUE", normalBalance: "DEBIT", seed: true }),
    );
    expect(invalid.status).toBe(400);
    expect(invalid.headers.get("Cache-Control")).toBe("no-store");
    expect(await invalid.json()).toEqual({ error: "Validation failed" });
    expect(fetch).not.toHaveBeenCalled();

    const parentId = "33333333-3333-4333-8333-333333333333";
    (fetch as ReturnType<typeof vi.fn>).mockResolvedValueOnce(
      new Response(
        JSON.stringify({
          id: "44444444-4444-4444-8444-444444444444",
          code: "1000",
          name: "Bank",
          accountType: "ASSET",
          normalBalance: "DEBIT",
          parentAccountId: parentId,
          status: "ACTIVE",
        }),
        { status: 200 },
      ),
    );
    const created = await createAccount(
      requestFor("/api/bff/admin/accounts", {
        code: " 1000 ",
        name: " Bank ",
        accountType: "ASSET",
        normalBalance: "DEBIT",
        parentAccountId: parentId,
      }),
    );
    expect(created.status).toBe(200);
    expect(created.headers.get("Cache-Control")).toBe("no-store");
    const [url, init] = (fetch as ReturnType<typeof vi.fn>).mock.calls[0] as [string, RequestInit];
    expect(url).toBe("http://127.0.0.1:8080/api/v1/organizations/org-1/accounts");
    expect(JSON.parse(String(init.body))).toEqual({
      code: "1000",
      name: "Bank",
      accountType: "ASSET",
      normalBalance: "DEBIT",
      parentAccountId: parentId,
    });
    expect(created.headers.get("Authorization")).toBeNull();

    (fetch as ReturnType<typeof vi.fn>).mockResolvedValueOnce(
      new Response(JSON.stringify({ message: "Account code already exists in this organization" }), { status: 400 }),
    );
    const duplicate = await createAccount(
      requestFor("/api/bff/admin/accounts", { code: "1000", name: "Bank", accountType: "ASSET", normalBalance: "DEBIT" }),
    );
    expect(duplicate.status).toBe(400);
    expect(await duplicate.json()).toEqual({ error: "Validation failed" });
  });

  it("rejects an assignment for a business outside scope before Spring", async () => {
    const response = await assignUser(
      requestFor("/api/bff/admin/businesses/33333333-3333-4333-8333-333333333333/assignments", {
        userId: "user-2",
        businessRole: "LEDGER_VIEWER",
      }),
      { params: Promise.resolve({ businessId: "33333333-3333-4333-8333-333333333333" }) },
    );
    expect(response.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("lets an organization admin create a user without forwarding confirmPassword", async () => {
    const rejected = await createUser(
      requestFor("/api/bff/admin/users", {
        firstName: "Ada",
        lastName: "Lovelace",
        username: "ada",
        password: "initial-password-1",
        confirmPassword: "initial-password-1",
        assignments: [],
      }),
    );
    expect(rejected.status).toBe(400);
    expect(fetch).not.toHaveBeenCalled();
    (fetch as ReturnType<typeof vi.fn>).mockResolvedValueOnce(
      new Response(JSON.stringify({ userId: "user-9", username: "ada", passwordChangeRequired: true }), { status: 200 }),
    );
    const created = await createUser(
      requestFor("/api/bff/admin/users", {
        firstName: "Ada",
        lastName: "Lovelace",
        username: "ada",
        password: "initial-password-1",
        assignments: [],
      }),
    );
    expect(created.status).toBe(200);
    expect(created.headers.get("Cache-Control")).toBe("no-store");
    expect(JSON.stringify(await created.json())).not.toContain("initial-password-1");
    const init = (fetch as ReturnType<typeof vi.fn>).mock.calls.at(-1)?.[1] as RequestInit;
    expect(String(init.body)).not.toContain("confirmPassword");
    expect((init.headers as Record<string, string>)["Idempotency-Key"]).toBe("admin-key-12345678");
    const retry = await createUser(
      requestFor("/api/bff/admin/users", {
        firstName: "Ada",
        lastName: "Lovelace",
        username: "ada",
        password: "initial-password-1",
        assignments: [],
      }),
    );
    expect(retry.status).toBe(200);
    expect((fetch as ReturnType<typeof vi.fn>).mock.calls.at(-1)?.[0]).toBe(
      (fetch as ReturnType<typeof vi.fn>).mock.calls.at(-2)?.[0],
    );
  });

  it("lets a business admin list users and blocks create", async () => {
    vi.mocked(springAccessContext).mockResolvedValue({
      userId: "user-1",
      organizations: [
        {
          organizationId: "org-1",
          name: "Org",
          slug: "org",
          orgRole: "MEMBER",
          organizationCapabilities: ["admin.business"],
          capabilities: ["admin.business"],
          businesses: [{ businessId: BUSINESS_ID, name: "Shop", status: "ACTIVE", businessRole: "BUSINESS_ADMIN", capabilities: ["admin.business"] }],
        },
      ],
    });
    (fetch as ReturnType<typeof vi.fn>).mockResolvedValueOnce(
      new Response(JSON.stringify([{ userId: "user-2", displayName: "Ada", assignments: [] }]), { status: 200 }),
    );
    const listed = await listUsers(new Request("http://127.0.0.1:3000/api/bff/admin/users?org=org-1"));
    expect(listed.status).toBe(200);
    expect(JSON.stringify(await listed.json())).not.toContain("password");
    const created = await createUser(requestFor("/api/bff/admin/users", { username: "ada", password: "initial-password-1" }));
    expect(created.status).toBe(403);
  });
});
