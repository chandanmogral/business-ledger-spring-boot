import { afterEach, describe, expect, it, vi } from "vitest";

const VALID_KEY = Buffer.alloc(32, 7).toString("base64");

describe("getBffServerConfig security", () => {
  afterEach(() => {
    vi.unstubAllEnvs();
    vi.resetModules();
  });

  async function loadConfig(env: Record<string, string>) {
    vi.stubEnv("NODE_ENV", env.NODE_ENV ?? "production");
    vi.stubEnv("SPRING_API_BASE_URL", env.SPRING_API_BASE_URL ?? "http://api:8080");
    vi.stubEnv("WEB_ALLOWED_ORIGINS", env.WEB_ALLOWED_ORIGINS ?? "https://login.example.com");
    vi.stubEnv("WEB_BFF_DATABASE_URL", env.WEB_BFF_DATABASE_URL ?? "postgres://x");
    vi.stubEnv("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64", env.WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64 ?? VALID_KEY);
    if (env.WEB_BFF_LOCAL_LOOPBACK) {
      vi.stubEnv("WEB_BFF_LOCAL_LOOPBACK", env.WEB_BFF_LOCAL_LOOPBACK);
    }
    if (env.WEB_SESSION_COOKIE_SECURE) {
      vi.stubEnv("WEB_SESSION_COOKIE_SECURE", env.WEB_SESSION_COOKIE_SECURE);
    }
    const mod = await import("./env");
    mod.resetBffServerConfigCacheForTests();
    return mod.getBffServerConfig();
  }

  it("requires Secure cookies in production without local loopback flag", async () => {
    await expect(
      loadConfig({
        NODE_ENV: "production",
        WEB_SESSION_COOKIE_SECURE: "false",
        WEB_ALLOWED_ORIGINS: "https://login.example.com",
      }),
    ).rejects.toThrow(/WEB_SESSION_COOKIE_SECURE/);
  });

  it("allows non-Secure cookies only with loopback HTTP origins and explicit opt-out", async () => {
    const cfg = await loadConfig({
      NODE_ENV: "production",
      WEB_BFF_LOCAL_LOOPBACK: "true",
      WEB_SESSION_COOKIE_SECURE: "false",
      WEB_ALLOWED_ORIGINS: "http://127.0.0.1:3000,http://localhost:3000",
    });
    expect(cfg.cookieSecure).toBe(false);
  });

  it("rejects short encryption keys when local loopback is enabled", async () => {
    await expect(
      loadConfig({
        NODE_ENV: "production",
        WEB_BFF_LOCAL_LOOPBACK: "true",
        WEB_SESSION_COOKIE_SECURE: "false",
        WEB_ALLOWED_ORIGINS: "http://127.0.0.1:3000",
        WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64: Buffer.alloc(8).toString("base64"),
      }),
    ).rejects.toThrow(/32 bytes/);
  });
});