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
const springPlatformUpdateOrganization = vi.fn();
const springPlatformPermanentlyBlockOrganization = vi.fn();
const springPlatformOrganization = vi.fn();
const springPlatformUpdateOrganizationDetails = vi.fn();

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
  springPlatformUpdateOrganization: (...args: unknown[]) => springPlatformUpdateOrganization(...args),
  springPlatformPermanentlyBlockOrganization: (...args: unknown[]) => springPlatformPermanentlyBlockOrganization(...args),
  springPlatformOrganization: (...args: unknown[]) => springPlatformOrganization(...args),
  springPlatformUpdateOrganizationDetails: (...args: unknown[]) => springPlatformUpdateOrganizationDetails(...args),
  SpringApiError: class SpringApiError extends Error {
    constructor(
      readonly status: number,
      readonly code?: string,
      readonly detail?: string,
    ) {
      super("failed");
    }
  },
}));

import { POST as passwordLogin } from "@/app/api/bff/auth/password/login/route";
import { POST as passwordChange } from "@/app/api/bff/auth/password/change/route";
import { GET as listOrganizations, POST as createOrganization } from "@/app/api/bff/platform/organizations/route";
import {
  GET as getOrganization,
  PATCH as updateOrganization,
  PUT as updateOrganizationDetails,
} from "@/app/api/bff/platform/organizations/[organizationId]/route";
import { POST as blockOrganization } from "@/app/api/bff/platform/organizations/[organizationId]/permanent-block/route";
import { SpringApiError } from "./spring-api";

const ORG_ID = "2f0b6a8e-6f43-4d38-9a3a-0c5d2a7c1e11";

function registration(overrides: Record<string, unknown> = {}) {
  return {
    name: "North",
    slug: "north",
    address: { addressLine1: "1 Road", addressLine2: null, city: "Pune", stateRegion: "MH", postalCode: "411001", country: "India" },
    billing: {
      billDate: "2026-12-01",
      billingEmail: "billing@example.test",
      paidThroughDate: null,
      billingAmountMinor: "100000",
      pendingAmountMinor: "0",
      currency: "INR",
      managerName: "Meera",
    },
    firstAdmin: {
      firstName: "Ada",
      lastName: "L",
      phone: "+91 98450 12345",
      email: "a@example.test",
      username: "ada",
      password: "first-admin-secret-1",
    },
    ...overrides,
  };
}

function writeRequest(url: string, method: string, body: unknown) {
  return new Request(url, {
    method,
    headers: { origin: "http://127.0.0.1:3000", "content-type": "application/json", "x-csrf-token": "csrf-good" },
    body: JSON.stringify(body),
  });
}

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
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", registration({ ledgerId: "nope" })),
    );
    expect(extra.status).toBe(400);
    expect(springPlatformCreateOrganization).not.toHaveBeenCalled();
  });

  it("forwards only allowlisted registration fields and never a password confirmation", async () => {
    const confirm = registration();
    (confirm.firstAdmin as Record<string, unknown>).passwordConfirm = "first-admin-secret-1";
    const rejected = await createOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", confirm),
    );
    expect(rejected.status).toBe(400);
    const blockAtCreate = await createOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", registration({ permanentlyBlock: true })),
    );
    expect(blockAtCreate.status).toBe(400);
    const nestedExtra = registration();
    (nestedExtra.billing as Record<string, unknown>).ledgerTotal = 5;
    expect(
      (await createOrganization(writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", nestedExtra))).status,
    ).toBe(400);
    expect(springPlatformCreateOrganization).not.toHaveBeenCalled();

    springPlatformCreateOrganization.mockResolvedValue({
      organization: { id: ORG_ID, name: "North", slug: "north", status: "ACTIVE" },
      firstAdmin: { userId: "u-1", username: "ada", passwordChangeRequired: true },
    });
    const created = await createOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", registration()),
    );
    expect(created.status).toBe(201);
    expect(created.headers.get("cache-control")).toBe("no-store");
    const createdBody = JSON.stringify(await created.json());
    expect(createdBody).not.toContain("first-admin-secret-1");
    expect(createdBody).toContain("passwordChangeRequired");
    expect(springPlatformCreateOrganization).toHaveBeenCalledWith("spring-access", registration());
  });

  it("requires CSRF and maps upstream conflicts and validation to distinct responses", async () => {
    const noCsrf = await createOrganization(
      new Request("http://127.0.0.1:3000/api/bff/platform/organizations", {
        method: "POST",
        headers: { origin: "http://127.0.0.1:3000", "content-type": "application/json" },
        body: JSON.stringify(registration()),
      }),
    );
    expect(noCsrf.status).toBe(403);
    expect(springPlatformCreateOrganization).not.toHaveBeenCalled();

    springPlatformCreateOrganization.mockRejectedValueOnce(new SpringApiError(409, "SLUG_TAKEN", "Organization slug is already in use"));
    const conflict = await createOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", registration()),
    );
    expect(conflict.status).toBe(409);
    expect(await conflict.json()).toMatchObject({ code: "SLUG_TAKEN" });

    springPlatformCreateOrganization.mockRejectedValueOnce(new SpringApiError(400, "PASSWORD_POLICY", "Password does not meet the password policy"));
    const policy = await createOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", registration()),
    );
    expect(policy.status).toBe(400);
    expect(await policy.json()).toMatchObject({ code: "PASSWORD_POLICY" });

    springPlatformCreateOrganization.mockRejectedValueOnce(new SpringApiError(500));
    const upstream = await createOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations", "POST", registration()),
    );
    expect(upstream.status).toBe(502);
    expect(await upstream.json()).toMatchObject({ code: "UPSTREAM_UNAVAILABLE" });
  });

  it("keeps suspend/reactivate on PATCH and refuses a permanent block there", async () => {
    const params = { params: Promise.resolve({ organizationId: ORG_ID }) };
    springPlatformUpdateOrganization.mockResolvedValue({ id: ORG_ID, status: "SUSPENDED" });
    const suspended = await updateOrganization(
      writeRequest(`http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}`, "PATCH", { status: "SUSPENDED" }),
      params,
    );
    expect(suspended.status).toBe(200);
    expect(springPlatformUpdateOrganization).toHaveBeenCalledWith("spring-access", ORG_ID, { status: "SUSPENDED" });

    const blockViaPatch = await updateOrganization(
      writeRequest(`http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}`, "PATCH", {
        status: "PERMANENTLY_BLOCKED",
      }),
      { params: Promise.resolve({ organizationId: ORG_ID }) },
    );
    expect(blockViaPatch.status).toBe(400);
    const rename = await updateOrganization(
      writeRequest(`http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}`, "PATCH", { name: "Renamed", status: "ACTIVE" }),
      { params: Promise.resolve({ organizationId: ORG_ID }) },
    );
    expect(rename.status).toBe(400);
    expect(springPlatformUpdateOrganization).toHaveBeenCalledTimes(1);

    springPlatformUpdateOrganization.mockRejectedValueOnce(
      new SpringApiError(409, "ORGANIZATION_PERMANENTLY_BLOCKED", "Organization is permanently blocked and cannot be changed"),
    );
    const reverse = await updateOrganization(
      writeRequest(`http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}`, "PATCH", { status: "ACTIVE" }),
      { params: Promise.resolve({ organizationId: ORG_ID }) },
    );
    expect(reverse.status).toBe(409);
    expect(await reverse.json()).toMatchObject({ code: "ORGANIZATION_PERMANENTLY_BLOCKED" });
  });

  it("reads one organization and edits details without name, slug or username", async () => {
    const params = () => ({ params: Promise.resolve({ organizationId: ORG_ID }) });
    const url = `http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}`;
    springPlatformOrganization.mockResolvedValue({ organization: { id: ORG_ID }, primaryAdmin: { username: "ada" } });
    const detail = await getOrganization(new Request(url), params());
    expect(detail.status).toBe(200);
    expect(detail.headers.get("cache-control")).toBe("no-store");
    expect(springPlatformOrganization).toHaveBeenCalledWith("spring-access", ORG_ID);

    const { address, billing } = registration();
    const contact = { firstName: "Ada", lastName: "L", phone: "+91 98450 12345", email: "a@example.test" };
    for (const body of [
      { name: "Renamed", address, billing, primaryAdmin: contact },
      { slug: "renamed", address, billing, primaryAdmin: contact },
      { address, billing, primaryAdmin: { ...contact, username: "other" } },
      { address, billing, primaryAdmin: { ...contact, password: "x" } },
    ]) {
      expect((await updateOrganizationDetails(writeRequest(url, "PUT", body), params())).status).toBe(400);
    }
    const noCsrf = await updateOrganizationDetails(
      new Request(url, {
        method: "PUT",
        headers: { origin: "http://127.0.0.1:3000", "content-type": "application/json" },
        body: JSON.stringify({ address, billing, primaryAdmin: contact }),
      }),
      params(),
    );
    expect(noCsrf.status).toBe(403);
    expect(springPlatformUpdateOrganizationDetails).not.toHaveBeenCalled();

    springPlatformUpdateOrganizationDetails.mockResolvedValue({ organization: { id: ORG_ID } });
    const saved = await updateOrganizationDetails(writeRequest(url, "PUT", { address, billing, primaryAdmin: contact }), params());
    expect(saved.status).toBe(200);
    expect(springPlatformUpdateOrganizationDetails).toHaveBeenCalledWith("spring-access", ORG_ID, {
      address,
      billing,
      primaryAdmin: contact,
    });

    springPlatformUpdateOrganizationDetails.mockRejectedValueOnce(
      new SpringApiError(409, "ADMIN_IDENTITY_TAKEN", "That email or username is already in use"),
    );
    const clash = await updateOrganizationDetails(writeRequest(url, "PUT", { address, billing, primaryAdmin: contact }), params());
    expect(clash.status).toBe(409);
    expect(await clash.json()).toMatchObject({ code: "ADMIN_IDENTITY_TAKEN" });
  });

  it("forwards only reason and confirmation to the permanent block endpoint", async () => {
    const params = () => ({ params: Promise.resolve({ organizationId: ORG_ID }) });
    const extra = await blockOrganization(
      writeRequest(`http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}/permanent-block`, "POST", {
        reason: "Fraud",
        confirmSlug: "north",
        status: "ACTIVE",
      }),
      params(),
    );
    expect(extra.status).toBe(400);
    const badId = await blockOrganization(
      writeRequest("http://127.0.0.1:3000/api/bff/platform/organizations/x/permanent-block", "POST", { reason: "r", confirmSlug: "n" }),
      { params: Promise.resolve({ organizationId: "../x" }) },
    );
    expect(badId.status).toBe(400);
    expect(springPlatformPermanentlyBlockOrganization).not.toHaveBeenCalled();

    springPlatformPermanentlyBlockOrganization.mockResolvedValue({ id: ORG_ID, status: "PERMANENTLY_BLOCKED" });
    const blocked = await blockOrganization(
      writeRequest(`http://127.0.0.1:3000/api/bff/platform/organizations/${ORG_ID}/permanent-block`, "POST", {
        reason: "Fraud",
        confirmSlug: "north",
      }),
      params(),
    );
    expect(blocked.status).toBe(200);
    expect(springPlatformPermanentlyBlockOrganization).toHaveBeenCalledWith("spring-access", ORG_ID, {
      reason: "Fraud",
      confirmSlug: "north",
    });
  });
});
