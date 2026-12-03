import { describe, expect, it, vi } from "vitest";

vi.mock("../env", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../env")>();
  return {
    ...actual,
    getBffServerConfig: () => ({
      webOrigins: ["http://127.0.0.1:3000"],
      cookieSecure: false,
      springApiBaseUrl: "http://127.0.0.1:8080",
      databaseUrl: "postgres://local/test",
      sessionEncryptionKeyBase64: Buffer.alloc(32, 1).toString("base64"),
      sessionEncryptionKeyId: "v1",
      nodeEnv: "test",
    }),
  };
});

import { assertBrowserOrigin, BffRequestError, readJsonBody } from "./bff-route";

describe("bff-route", () => {
  it("rejects disallowed Origin", () => {
    const request = new Request("http://127.0.0.1:3000/api/bff/auth/logout", {
      method: "POST",
      headers: { origin: "http://attacker.local" },
    });
    const result = assertBrowserOrigin(request);
    expect(result).not.toBe("http://attacker.local");
    if (typeof result === "object" && "status" in result) {
      expect(result.status).toBe(403);
    }
  });

  it("accepts configured Origin", () => {
    const request = new Request("http://127.0.0.1:3000/api/bff/auth/logout", {
      method: "POST",
      headers: { origin: "http://127.0.0.1:3000" },
    });
    expect(assertBrowserOrigin(request)).toBe("http://127.0.0.1:3000");
  });

  it("rejects oversized JSON bodies", async () => {
    const request = new Request("http://127.0.0.1:3000", {
      method: "POST",
      body: "x".repeat(40_000),
    });
    await expect(readJsonBody(request)).rejects.toBeInstanceOf(BffRequestError);
  });
});