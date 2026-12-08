import { beforeEach, describe, expect, it, vi } from "vitest";
import { encryptAesGcm, sha256 } from "./crypto";
import { absoluteExpiresAt, idleExpiresAt } from "./session/policy";
import type { BffSessionRow } from "./bff-session-repository";

const findBffSessionByTokenHash = vi.fn();
const getSessionTokenOrNull = vi.fn();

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
  return { ...actual, getSessionTokenOrNull: (...args: unknown[]) => getSessionTokenOrNull(...args) };
});

vi.mock("./bff-session-service", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./bff-session-service")>();
  return {
    ...actual,
    resolveSessionView: vi.fn().mockResolvedValue({
      view: { authenticated: true, sessionId: "sess-1" },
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
        orgRole: "LEDGER_VIEWER",
        organizationCapabilities: ["nav.activity", "read.reports"],
        capabilities: ["read.reports"],
        businesses: [{ businessId: "22222222-2222-4222-8222-222222222222", name: "Shop", capabilities: ["read.reports"] }],
      },
    ],
  }),
  springMe: vi.fn(),
  springRefresh: vi.fn(),
  springLogout: vi.fn(),
  SpringApiError: class SpringApiError extends Error {},
}));

import { POST as createExport } from "@/app/api/bff/financial/reports/exports/route";
import { GET as downloadExport } from "@/app/api/bff/financial/reports/exports/[exportId]/download/route";

const EXPORT_ID = "33333333-3333-4333-8333-333333333333";

function sessionRow(): BffSessionRow {
  const created = new Date();
  return {
    id: "sess-1",
    userId: "user-1",
    backendRefreshFamilyId: "fam-1",
    credentialCiphertext: encryptAesGcm("{}", Buffer.alloc(32, 9)),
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

function post(body: unknown, headers: Record<string, string> = {}, org = "org-1"): Request {
  return new Request(`http://127.0.0.1:3000/api/bff/financial/reports/exports?org=${org}`, {
    method: "POST",
    headers: {
      origin: "http://127.0.0.1:3000",
      "x-csrf-token": "csrf-good",
      "idempotency-key": "export-key-12345678",
      "content-type": "application/json",
      ...headers,
    },
    body: JSON.stringify(body),
  });
}

describe("report export BFF routes", () => {
  beforeEach(() => {
    findBffSessionByTokenHash.mockReset();
    findBffSessionByTokenHash.mockResolvedValue(sessionRow());
    getSessionTokenOrNull.mockReset();
    getSessionTokenOrNull.mockResolvedValue("session-opaque");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(JSON.stringify({ id: EXPORT_ID, status: "PENDING" }), { status: 200 })),
    );
  });

  it("blocks a missing origin and CSRF token before Spring", async () => {
    const origin = await createExport(post({ format: "CSV", reportType: "OVERVIEW", parameters: {} }, { origin: "https://evil.example" }));
    expect(origin.status).toBe(403);
    expect(origin.headers.get("Cache-Control")).toBe("no-store");
    const csrf = await createExport(post({ format: "CSV", reportType: "OVERVIEW", parameters: {} }, { "x-csrf-token": "" }));
    expect(csrf.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("requires an idempotency key and rejects another organization before Spring", async () => {
    const missing = await createExport(post({ format: "CSV", reportType: "OVERVIEW", parameters: {} }, { "idempotency-key": "" }));
    expect(missing.status).toBe(400);
    const crossOrg = await createExport(post({ format: "CSV", reportType: "OVERVIEW", parameters: {} }, {}, "org-other"));
    expect(crossOrg.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("does not call Spring for organization activity without org-admin access", async () => {
    const response = await createExport(
      post({
        format: "CSV",
        reportType: "ORG_ACTIVITY",
        parameters: { fromDate: "2026-01-01", toDate: "2026-01-31" },
      }),
    );
    expect(response.status).toBe(403);
    expect(fetch).not.toHaveBeenCalled();
  });

  it("rejects an export whose business scope does not match the selected businesses", async () => {
    const response = await createExport(
      new Request(
        "http://127.0.0.1:3000/api/bff/financial/reports/exports?org=org-1&business=22222222-2222-4222-8222-222222222222",
        {
          method: "POST",
          headers: {
            origin: "http://127.0.0.1:3000",
            "x-csrf-token": "csrf-good",
            "idempotency-key": "export-key-12345678",
            "content-type": "application/json",
          },
          body: JSON.stringify({ format: "CSV", reportType: "OVERVIEW", parameters: {} }),
        },
      ),
    );
    expect(response.status).toBe(403);
    expect(await response.json()).toEqual({ error: "Forbidden" });
    expect(fetch).not.toHaveBeenCalled();
  });

  it("rejects PDF locally and forwards a stable key for CSV overview", async () => {
    const pdf = await createExport(post({ format: "PDF", reportType: "OVERVIEW", parameters: {} }));
    expect(pdf.status).toBe(400);
    expect(fetch).not.toHaveBeenCalled();
    const created = await createExport(post({ format: "CSV", reportType: "OVERVIEW", parameters: {} }));
    expect(created.status).toBe(200);
    const init = (fetch as ReturnType<typeof vi.fn>).mock.calls[0]?.[1] as RequestInit;
    expect((init.headers as Record<string, string>)["Idempotency-Key"]).toBe("export-key-12345678");
    expect(String((fetch as ReturnType<typeof vi.fn>).mock.calls[0]?.[0])).toContain("/api/v1/organizations/org-1/reports/exports");
    expect(created.headers.get("Cache-Control")).toBe("no-store");
  });

  it("streams a CSV download with an attachment name and no bearer token", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        new Response("date,amount\n", {
          status: 200,
          headers: {
            "content-type": "text/csv; charset=utf-8",
            "content-disposition": 'attachment; filename="overview-33333333-3333-4333-8333-333333333333.csv"',
          },
        }),
      ),
    );
    const response = await downloadExport(
      new Request(`http://127.0.0.1:3000/api/bff/financial/reports/exports/${EXPORT_ID}/download?org=org-1`),
      { params: Promise.resolve({ exportId: EXPORT_ID }) },
    );
    expect(response.status).toBe(200);
    expect(response.headers.get("Cache-Control")).toBe("no-store");
    expect(response.headers.get("Content-Type")).toContain("text/csv");
    expect(response.headers.get("Content-Disposition")).toContain("attachment;");
    expect(response.headers.get("Authorization")).toBeNull();
    expect(await response.text()).toBe("date,amount\n");
    const forbidden = await downloadExport(
      new Request("http://127.0.0.1:3000/api/bff/financial/reports/exports/not-a-uuid/download?org=org-1"),
      { params: Promise.resolve({ exportId: "not-a-uuid" }) },
    );
    expect(forbidden.status).toBe(404);
  });
});
