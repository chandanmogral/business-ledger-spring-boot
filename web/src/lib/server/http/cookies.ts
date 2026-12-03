import "server-only";
import { cookies } from "next/headers";
import { getBffServerConfig } from "../env";

export const SESSION_COOKIE_NAME = "__Host-bl_session";
export const SESSION_COOKIE_NAME_DEV = "bl_session";

export function sessionCookieName(): string {
  return getBffServerConfig().cookieSecure ? SESSION_COOKIE_NAME : SESSION_COOKIE_NAME_DEV;
}

export async function readSessionCookie(): Promise<string | null> {
  const store = await cookies();
  const name = sessionCookieName();
  return store.get(name)?.value ?? null;
}

export function sessionCookieOptions(maxAgeSeconds: number) {
  const { cookieSecure } = getBffServerConfig();
  return {
    httpOnly: true,
    secure: cookieSecure,
    sameSite: "lax" as const,
    path: "/",
    maxAge: maxAgeSeconds,
  };
}

export function clearSessionCookieOptions() {
  const { cookieSecure } = getBffServerConfig();
  return {
    httpOnly: true,
    secure: cookieSecure,
    sameSite: "lax" as const,
    path: "/",
    maxAge: 0,
  };
}