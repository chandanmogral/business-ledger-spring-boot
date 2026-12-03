/** Validates BFF session encryption key material (always required). */

const CANONICAL_BASE64 = /^[A-Za-z0-9+/]+={0,2}$/;

function stripPadding(value: string): string {
  return value.replace(/=+$/, "");
}

/** Decode and require canonical Base64 encoding of exactly 32 bytes. */
export function decodeAndValidateSessionEncryptionKey(base64: string): Buffer {
  const trimmed = base64.trim();
  if (!trimmed) {
    throw new Error("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64 is required");
  }
  if (!CANONICAL_BASE64.test(trimmed)) {
    throw new Error("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64 must use canonical Base64");
  }
  if (trimmed.length % 4 !== 0) {
    throw new Error("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64 must use canonical Base64");
  }
  const key = Buffer.from(trimmed, "base64");
  const roundTrip = key.toString("base64");
  if (stripPadding(roundTrip) !== stripPadding(trimmed)) {
    throw new Error("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64 must be canonical Base64 of the decoded key");
  }
  if (key.length !== 32) {
    throw new Error("WEB_BFF_SESSION_ENCRYPTION_KEY_BASE64 must decode to exactly 32 bytes");
  }
  return key;
}