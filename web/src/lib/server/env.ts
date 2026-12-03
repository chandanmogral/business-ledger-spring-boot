import "server-only";

import { assertLocalLoopbackOriginsOnly } from "./loopback-origins";
import { decodeAndValidateSessionEncryptionKey } from "./session-key-policy";

export type BffServerConfig = {
  springApiBaseUrl: string;
  webOrigins: string[];
  databaseUrl: string;
  sessionEncryptionKeyBase64: string;
  sessionEncryptionKeyId: string;
  cookieSecure: boolean;
  nodeEnv: string;
};

let cached: BffServerConfig | null = null;

function requireEnv(name: string): string {
  const value = process.env[name]?.trim();
  if (!value) {
    throw new Error(`Missing required server configuration: ${name}`);
  }
  return value;
}

function parseOrigins(raw: string): string[] {
  return raw
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);
}

export function getBffServerConfig(): BffServerConfig {
  if (cached) {
    return cached;
  }
  const nodeEnv = process.env.NODE_ENV ?? "development";
  const springApiBaseUrl = requireEnv("SPRING_API_BASE_URL").replace(/\/$/, "");
  const webOrigins = parseOrigins(requireEnv("WEB_ALLOWED_ORIGINS"));
  if (webOrigins.length === 0 || webOrigins.some((o) => o.includes("*"))) {
    throw new Error("WEB_ALLOWED_ORIGINS must list exact origins without wildcards");
  }
  const databaseUrl = requireEnv("WEB_BFF_DATABASE_URL");
  const sessionEncryptionKeyBase64 = requireEnv("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64");
  decodeAndValidateSessionEncryptionKey(sessionEncryptionKeyBase64);

  const sessionEncryptionKeyId = process.env.WEB_BFF_SESSION_ENCRYPTION_KEY_ID?.trim() || "v1";
  const localLoopback =
    process.env.WEB_BFF_LOCAL_LOOPBACK === "true" || process.env.WEB_BFF_LOCAL_LOOPBACK === "1";

  const cookieSecureExplicit = process.env.WEB_SESSION_COOKIE_SECURE;
  let cookieSecure =
    cookieSecureExplicit === "true" ||
    (cookieSecureExplicit !== "false" && nodeEnv === "production");

  if (localLoopback) {
    assertLocalLoopbackOriginsOnly(webOrigins);
    if (cookieSecureExplicit !== "false") {
      cookieSecure = true;
    } else {
      cookieSecure = false;
    }
  } else if (nodeEnv === "production" && !cookieSecure) {
    throw new Error("WEB_SESSION_COOKIE_SECURE must be true in production");
  }

  cached = {
    springApiBaseUrl,
    webOrigins,
    databaseUrl,
    sessionEncryptionKeyBase64,
    sessionEncryptionKeyId,
    cookieSecure,
    nodeEnv,
  };
  return cached;
}

export function isOriginAllowed(origin: string | null, config: BffServerConfig): boolean {
  if (!origin) {
    return false;
  }
  return config.webOrigins.includes(origin);
}

/** @internal Resets cached config between tests. */
export function resetBffServerConfigCacheForTests(): void {
  cached = null;
}