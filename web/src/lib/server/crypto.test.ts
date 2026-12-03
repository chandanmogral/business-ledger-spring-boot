import { describe, expect, it } from "vitest";
import { decryptAesGcm, encryptAesGcm, decodeSessionKey } from "./crypto";

describe("credential encryption", () => {
  it("round-trips AES-GCM ciphertext", () => {
    const key = Buffer.alloc(32, 7);
    const plaintext = JSON.stringify({ accessToken: "a", refreshToken: "r" });
    const ciphertext = encryptAesGcm(plaintext, key);
    expect(decryptAesGcm(ciphertext, key)).toBe(plaintext);
    expect(decodeSessionKey(key.toString("base64")).equals(key)).toBe(true);
  });
});