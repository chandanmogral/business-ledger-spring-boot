import { describe, expect, it } from "vitest";
import {
  ABSOLUTE_SESSION_MS,
  IDLE_TIMEOUT_MS,
  absoluteExpiresAt,
  idleExpiresAt,
  sessionIsExpired,
} from "./policy";

describe("session policy", () => {
  it("uses 30 minute idle and 24 hour absolute limits", () => {
    expect(IDLE_TIMEOUT_MS).toBe(30 * 60 * 1000);
    expect(ABSOLUTE_SESSION_MS).toBe(24 * 60 * 60 * 1000);
  });

  it("flags idle expiry without extending absolute deadline", () => {
    const created = new Date("2026-01-01T12:00:00Z");
    const absolute = absoluteExpiresAt(created);
    const idle = idleExpiresAt(new Date("2026-01-01T12:25:00Z"));
    expect(
      sessionIsExpired({
        revokedAt: null,
        absoluteExpiresAt: absolute,
        idleExpiresAt: idle,
        now: new Date("2026-01-01T12:56:00Z"),
      }),
    ).toBe(true);
    expect(absolute.getTime()).toBe(created.getTime() + ABSOLUTE_SESSION_MS);
  });
});