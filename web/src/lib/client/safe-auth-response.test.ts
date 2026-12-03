import { describe, expect, it } from "vitest";

/** Keys allowed on passkey verify success JSON (browser-visible). */
const VERIFY_SUCCESS_KEYS = new Set([
  "authenticated",
  "user",
  "csrfToken",
  "absoluteExpiresAt",
  "idleExpiresAt",
]);

const FORBIDDEN_KEYS = ["accessToken", "refreshToken", "refreshExpiresAt", "accessExpiresAt"];

describe("browser auth response contract", () => {
  it("documents safe verify payload without backend tokens", () => {
    const sample = {
      authenticated: true,
      user: { userId: "1", loginEmail: "a", displayName: "A", status: "ACTIVE" },
      csrfToken: "opaque",
      absoluteExpiresAt: new Date().toISOString(),
      idleExpiresAt: new Date().toISOString(),
    };
    for (const key of Object.keys(sample)) {
      expect(VERIFY_SUCCESS_KEYS.has(key)).toBe(true);
    }
    for (const forbidden of FORBIDDEN_KEYS) {
      expect(sample).not.toHaveProperty(forbidden);
    }
  });
});