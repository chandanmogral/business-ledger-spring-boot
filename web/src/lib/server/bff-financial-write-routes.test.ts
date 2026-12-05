import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";

const TEST_KEY = Buffer.alloc(32, 9).toString("base64");
const springFinancialPost = vi.fn();
const springFinancialGet = vi.fn();
const executeSpringFinancialWrite = vi.fn();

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
  findBffSessionByTokenHash: vi.fn(),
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

const reservePreWriteRecoverySnapshot = vi.fn().mockResolvedValue({ sessionId: "sess-1", requestDigest: "d" });
const releaseAmbiguousWriteAfterDefinitiveFailure = vi.fn();

vi.mock("./bff-ambiguous-write", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-ambiguous-write")>();
  return {
    ...actual,
    getBlockingAmbiguousWriteKey: vi.fn().mockResolvedValue(null),
    reservePreWriteRecoverySnapshot: (...args: unknown[]) => reservePreWriteRecoverySnapshot(...args),
    releaseAmbiguousWriteAfterDefinitiveFailure: (...args: unknown[]) =>
      releaseAmbiguousWriteAfterDefinitiveFailure(...args),
  };
});

vi.mock("./bff-financial-write", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-financial-write")>();
  return {
    ...actual,
    executeSpringFinancialWrite: (...args: unknown[]) => executeSpringFinancialWrite(...args),
    springFinancialPost: (...args: unknown[]) => springFinancialPost(...args),
  };
});

vi.mock("./bff-financial", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-financial")>();
  return {
    ...actual,
    springFinancialGet: (...args: unknown[]) => springFinancialGet(...args),
  };
});

import { findBffSessionByTokenHash } from "./bff-session-repository";
import { POST as postEvent } from "@/app/api/bff/financial/ledgers/[ledgerId]/events/route";
import { POST as postTransfer } from "@/app/api/bff/financial/transfers/route";
import { POST as postReverse } from "@/app/api/bff/financial/ledgers/[ledgerId]/entries/[entryId]/reverse/route";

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

function authedRequest(url: string, body: unknown): Request {
  return new Request(url, {
    method: "POST",
    headers: {
      origin: "http://127.0.0.1:3000",
      "x-csrf-token": "csrf-good",
      "idempotency-key": "12345678-key",
      "content-type": "application/json",
    },
    body: JSON.stringify(body),
  });
}

describe("BFF financial write routes", () => {
  beforeEach(() => {
    reservePreWriteRecoverySnapshot.mockReset();
    reservePreWriteRecoverySnapshot.mockResolvedValue({ sessionId: "sess-1", requestDigest: "d" });
    executeSpringFinancialWrite.mockReset();
    executeSpringFinancialWrite.mockImplementation(async (execution) => {
      const reserve = await reservePreWriteRecoverySnapshot(
        execution.auth.sessionToken,
        {} as import("@/lib/ambiguous-write-recovery-types").AmbiguousWriteRecoveryRecord,
      );
      if (reserve instanceof Response) {
        return reserve;
      }
      return springFinancialPost(
        execution.auth.accessToken,
        execution.springPath,
        execution.springBody,
        execution.auth.idempotencyKey,
      );
    });
    springFinancialPost.mockReset();
    springFinancialGet.mockReset();
    const row = sessionRow();
    vi.mocked(findBffSessionByTokenHash).mockImplementation(async () => row);
    springFinancialGet.mockResolvedValue({ businessId: "biz-1" });
    springFinancialPost.mockResolvedValue({
      id: "entry-1",
      entryDate: "2026-01-01",
      description: "Test",
      reference: null,
      entryEvent: "INVOICE",
      amountPaise: 100,
      lines: [],
    });
  });

  it("does not forward to Spring when Origin header is missing", async () => {
    const request = new Request("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
      method: "POST",
      headers: {
        "x-csrf-token": "csrf-good",
        "idempotency-key": "12345678-key",
        "content-type": "application/json",
      },
      body: "{}",
    });
    const response = await postTransfer(request);
    expect(response.status).toBe(403);
    expect(springFinancialPost).not.toHaveBeenCalled();
  });

  it("does not forward to Spring when Origin is disallowed", async () => {
    const request = new Request("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
      method: "POST",
      headers: {
        origin: "http://evil.test",
        "x-csrf-token": "csrf-good",
        "idempotency-key": "12345678-key",
        "content-type": "application/json",
      },
      body: "{}",
    });
    const response = await postTransfer(request);
    expect(response.status).toBe(403);
    expect(springFinancialPost).not.toHaveBeenCalled();
    expect(response.headers.get("Cache-Control")).toBe("no-store");
  });

  it("does not forward to Spring when CSRF token is invalid", async () => {
    const request = new Request("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
      method: "POST",
      headers: {
        origin: "http://127.0.0.1:3000",
        "x-csrf-token": "wrong",
        "idempotency-key": "12345678-key",
        "content-type": "application/json",
      },
      body: "{}",
    });
    const response = await postTransfer(request);
    expect(response.status).toBe(403);
    expect(springFinancialPost).not.toHaveBeenCalled();
  });

  it("does not forward to Spring when Idempotency-Key is missing", async () => {
    const request = new Request("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
      method: "POST",
      headers: {
        origin: "http://127.0.0.1:3000",
        "x-csrf-token": "csrf-good",
        "content-type": "application/json",
      },
      body: "{}",
    });
    const response = await postTransfer(request);
    expect(response.status).toBe(400);
    expect(springFinancialPost).not.toHaveBeenCalled();
  });

  it("forwards event writes after the shared guard", async () => {
    const request = authedRequest("http://127.0.0.1:3000/api/bff/financial/ledgers/ledger-1/events?org=org-1", {
      eventType: "INVOICE",
      amountPaise: "10000",
      entryDate: "2026-01-01",
      description: "Test",
    });
    const response = await postEvent(request, { params: Promise.resolve({ ledgerId: "ledger-1" }) });
    expect(response.status).toBe(200);
    expect(springFinancialPost).toHaveBeenCalledOnce();
    expect(springFinancialPost.mock.calls[0]?.[1]).toBe("/api/v1/organizations/org-1/ledgers/ledger-1/events");
    expect(response.headers.get("Cache-Control")).toBe("no-store");
  });

  it("forwards transfer writes after the shared guard", async () => {
    springFinancialPost.mockResolvedValue({
      id: "xfer-1",
      sourceLedgerId: "src",
      destinationLedgerId: "dst",
      amountPaise: 100,
      outbound: {
        id: "out",
        entryDate: "2026-01-01",
        description: "Test",
        reference: null,
        entryEvent: "TRANSFER_OUT",
        amountPaise: 100,
        lines: [],
      },
      inbound: {
        id: "in",
        entryDate: "2026-01-01",
        description: "Test",
        reference: null,
        entryEvent: "TRANSFER_IN",
        amountPaise: 100,
        lines: [],
      },
    });
    const request = authedRequest("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
      sourceLedgerId: "src",
      destinationLedgerId: "dst",
      amountPaise: "100",
      entryDate: "2026-01-01",
      description: "Move",
    });
    const response = await postTransfer(request);
    expect(response.status).toBe(200);
    expect(springFinancialPost).toHaveBeenCalledOnce();
    expect(springFinancialPost.mock.calls[0]?.[1]).toBe("/api/v1/organizations/org-1/ledgers/transfers");
  });

  it("does not call Spring when slot reservation conflicts", async () => {
    reservePreWriteRecoverySnapshot.mockResolvedValue(
      new Response(JSON.stringify({ code: "unresolved_write_attempt" }), {
        status: 409,
        headers: { "Cache-Control": "no-store" },
      }),
    );
    const request = authedRequest("http://127.0.0.1:3000/api/bff/financial/transfers?org=org-1", {
      sourceLedgerId: "src",
      destinationLedgerId: "dst",
      amountPaise: "100",
      entryDate: "2026-01-01",
      description: "Move",
    });
    const response = await postTransfer(request);
    expect(response.status).toBe(409);
    expect(springFinancialPost).not.toHaveBeenCalled();
    expect(response.headers.get("Cache-Control")).toBe("no-store");
  });

  it("forwards reversal writes after the shared guard", async () => {
    const request = authedRequest(
      "http://127.0.0.1:3000/api/bff/financial/ledgers/ledger-1/entries/entry-1/reverse?org=org-1",
      {
        description: "Reversal",
        reason: "Mistake",
      },
    );
    const response = await postReverse(request, {
      params: Promise.resolve({ ledgerId: "ledger-1", entryId: "entry-1" }),
    });
    expect(response.status).toBe(200);
    expect(springFinancialPost).toHaveBeenCalledOnce();
    expect(springFinancialPost.mock.calls[0]?.[1]).toBe(
      "/api/v1/organizations/org-1/ledgers/ledger-1/entries/entry-1/reverse",
    );
  });
});