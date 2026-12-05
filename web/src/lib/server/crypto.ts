import { createCipheriv, createDecipheriv, createHash, randomBytes } from "node:crypto";

const GCM_TAG_BYTES = 16;
const GCM_IV_BYTES = 12;

export function sha256(data: string | Buffer): Buffer {
  return createHash("sha256").update(data).digest();
}

export function newOpaqueToken(): string {
  return randomBytes(32).toString("base64url");
}

export function decryptAesGcm(ciphertext: Buffer, key: Buffer, aad?: Buffer): string {
  if (ciphertext.length < GCM_IV_BYTES + GCM_TAG_BYTES) {
    throw new Error("Invalid ciphertext");
  }
  const iv = ciphertext.subarray(0, GCM_IV_BYTES);
  const tag = ciphertext.subarray(ciphertext.length - GCM_TAG_BYTES);
  const body = ciphertext.subarray(GCM_IV_BYTES, ciphertext.length - GCM_TAG_BYTES);
  const decipher = createDecipheriv("aes-256-gcm", key, iv);
  if (aad) {
    decipher.setAAD(aad);
  }
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(body), decipher.final()]).toString("utf8");
}

export function encryptAesGcm(plaintext: string, key: Buffer, aad?: Buffer): Buffer {
  const iv = randomBytes(GCM_IV_BYTES);
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  if (aad) {
    cipher.setAAD(aad);
  }
  const encrypted = Buffer.concat([cipher.update(plaintext, "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([iv, encrypted, tag]);
}

import { decodeAndValidateSessionEncryptionKey } from "./session-key-policy";

export function decodeSessionKey(base64: string): Buffer {
  return decodeAndValidateSessionEncryptionKey(base64);
}