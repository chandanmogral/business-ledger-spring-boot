import { beforeEach, describe, expect, it, vi } from "vitest";
import { reserveAndPersistAmbiguousWrite } from "./bff-session-repository";

type SessionState = {
  slotKey: string | null;
  digest: string | null;
  ciphertext: Buffer | null;
  revoked: boolean;
};

const sessions = new Map<string, SessionState>();
let lock: Promise<void> = Promise.resolve();

function withSlotLock<T>(fn: () => Promise<T>): Promise<T> {
  const run = lock.then(fn, fn);
  lock = run.then(
    () => undefined,
    () => undefined,
  );
  return run;
}

vi.mock("./db", () => ({
  getDbPool: () => ({
    connect: async () => ({
      query: async (sql: string, params?: unknown[]) =>
        withSlotLock(async () => {
          const text = sql.replace(/\s+/g, " ").trim();
          if (text === "BEGIN" || text === "COMMIT" || text === "ROLLBACK") {
            return { rows: [], rowCount: 0 };
          }
          if (text.startsWith("SELECT ambiguous_write_slot_key") && text.includes("FOR UPDATE")) {
            const sessionId = params?.[0] as string;
            const state = sessions.get(sessionId);
            if (!state || state.revoked) {
              return { rows: [] };
            }
            return {
              rows: [
                {
                  ambiguous_write_slot_key: state.slotKey,
                  ambiguous_write_request_digest: state.digest,
                },
              ],
            };
          }
          if (
            text.startsWith("UPDATE web_bff.session SET ambiguous_write_slot_key = $2") &&
            text.includes("ambiguous_write_slot_key IS NULL")
          ) {
            const sessionId = params?.[0] as string;
            const key = params?.[1] as string;
            const digest = params?.[2] as string;
            const ciphertext = params?.[3] as Buffer;
            const state = sessions.get(sessionId);
            if (!state || state.revoked || state.slotKey !== null) {
              return { rowCount: 0 };
            }
            state.slotKey = key;
            state.digest = digest;
            state.ciphertext = ciphertext;
            return { rowCount: 1 };
          }
          if (text.startsWith("UPDATE web_bff.session SET ambiguous_write_ciphertext = $4")) {
            const sessionId = params?.[0] as string;
            const key = params?.[1] as string;
            const digest = params?.[2] as string;
            const ciphertext = params?.[3] as Buffer;
            const state = sessions.get(sessionId);
            if (!state || state.slotKey !== key || state.digest !== digest) {
              return { rowCount: 0 };
            }
            state.ciphertext = ciphertext;
            return { rowCount: 1 };
          }
          return { rows: [], rowCount: 0 };
        }),
      release: () => {},
    }),
  }),
}));

describe("reserveAndPersistAmbiguousWrite concurrency", () => {
  const sessionId = "sess-concurrent";
  const ciphertext = Buffer.from("cipher");

  beforeEach(() => {
    sessions.clear();
    lock = Promise.resolve();
    sessions.set(sessionId, { slotKey: null, digest: null, ciphertext: null, revoked: false });
  });

  it("rejects a second different key after the first reserves the slot", async () => {
    expect(
      await reserveAndPersistAmbiguousWrite(sessionId, "tab-a-12345678", "digest-a", ciphertext),
    ).toEqual({ outcome: "reserved" });
    expect(
      await reserveAndPersistAmbiguousWrite(sessionId, "tab-b-12345678", "digest-b", ciphertext),
    ).toEqual({ outcome: "conflicted_key" });
  });

  it("rejects same key with different request digest", async () => {
    expect(
      await reserveAndPersistAmbiguousWrite(sessionId, "key-12345678", "digest-a", ciphertext),
    ).toEqual({ outcome: "reserved" });
    expect(
      await reserveAndPersistAmbiguousWrite(sessionId, "key-12345678", "digest-b", ciphertext),
    ).toEqual({ outcome: "conflicted_body" });
  });

  it("allows same key and digest retry", async () => {
    const key = "retry-key-12345678";
    const digest = "digest-same";
    expect(await reserveAndPersistAmbiguousWrite(sessionId, key, digest, ciphertext)).toEqual({
      outcome: "reserved",
    });
    expect(await reserveAndPersistAmbiguousWrite(sessionId, key, digest, ciphertext)).toEqual({
      outcome: "matched",
    });
  });
});