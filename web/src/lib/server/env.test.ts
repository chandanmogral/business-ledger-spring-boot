import { describe, expect, it } from "vitest";
import { isOriginAllowed, type BffServerConfig } from "./env";

const config: BffServerConfig = {
  springApiBaseUrl: "http://127.0.0.1:8080",
  webOrigins: ["http://127.0.0.1:3000", "http://localhost:3000"],
  databaseUrl: "postgres://local/test",
  sessionEncryptionKeyBase64: Buffer.alloc(32, 1).toString("base64"),
  sessionEncryptionKeyId: "v1",
  cookieSecure: false,
  nodeEnv: "test",
};

describe("isOriginAllowed", () => {
  it("rejects missing origin", () => {
    expect(isOriginAllowed(null, config)).toBe(false);
  });

  it("allows only configured exact origins", () => {
    expect(isOriginAllowed("http://127.0.0.1:3000", config)).toBe(true);
    expect(isOriginAllowed("http://evil.example", config)).toBe(false);
  });
});