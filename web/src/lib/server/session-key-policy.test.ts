import { describe, expect, it } from "vitest";
import { decodeAndValidateSessionEncryptionKey } from "./session-key-policy";

const VALID_KEY = Buffer.alloc(32, 11).toString("base64");

describe("decodeAndValidateSessionEncryptionKey", () => {
  it("accepts canonical 32-byte key", () => {
    const key = decodeAndValidateSessionEncryptionKey(VALID_KEY);
    expect(key.length).toBe(32);
    expect(key.toString("base64")).toBe(VALID_KEY);
  });

  it("rejects wrong decoded length", () => {
    expect(() => decodeAndValidateSessionEncryptionKey(Buffer.alloc(16).toString("base64"))).toThrow(
      /32 bytes/,
    );
  });

  it("rejects invalid characters in an otherwise valid key", () => {
    const corrupt = `${VALID_KEY.slice(0, 20)}!!!${VALID_KEY.slice(23)}`;
    expect(() => decodeAndValidateSessionEncryptionKey(corrupt)).toThrow(/canonical Base64/i);
  });

  it("rejects invalid padding", () => {
    expect(() => decodeAndValidateSessionEncryptionKey("AAAA====")).toThrow(/canonical/i);
  });

  it("rejects non-canonical encoding with interior whitespace", () => {
    const withSpace = `${VALID_KEY.slice(0, 10)} ${VALID_KEY.slice(10)}`;
    expect(() => decodeAndValidateSessionEncryptionKey(withSpace)).toThrow(/canonical/i);
  });

  it("accepts valid key with WEB_BFF_LOCAL_LOOPBACK path (env uses same validator)", () => {
    expect(decodeAndValidateSessionEncryptionKey(VALID_KEY).length).toBe(32);
  });
});
