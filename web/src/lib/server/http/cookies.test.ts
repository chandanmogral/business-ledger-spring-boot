import { beforeEach, describe, expect, it, vi } from "vitest";

let cookieSecure = false;

vi.mock("../env", () => ({
  getBffServerConfig: () => ({ cookieSecure }),
}));

import { sessionCookieName, sessionCookieOptions, clearSessionCookieOptions } from "./cookies";

describe("session cookie options", () => {
  beforeEach(() => {
    cookieSecure = false;
  });

  it("uses HttpOnly, lax, path /, and dev name without Secure", () => {
    expect(sessionCookieName()).toBe("bl_session");
    expect(sessionCookieOptions(3600)).toMatchObject({
      httpOnly: true,
      secure: false,
      sameSite: "lax",
      path: "/",
      maxAge: 3600,
    });
    expect(clearSessionCookieOptions()).toMatchObject({ maxAge: 0, httpOnly: true });
  });

  it("uses __Host- prefix when Secure", () => {
    cookieSecure = true;
    expect(sessionCookieName()).toBe("__Host-bl_session");
    expect(sessionCookieOptions(1).secure).toBe(true);
  });
});