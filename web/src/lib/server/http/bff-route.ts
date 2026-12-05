import "server-only";
import { NextResponse } from "next/server";
import { getBffServerConfig, isOriginAllowed } from "../env";
import { readSessionCookie, sessionCookieName, sessionCookieOptions, clearSessionCookieOptions } from "./cookies";

const MAX_JSON_BYTES = 32_768;

const NO_STORE_HEADERS = {
  "Cache-Control": "no-store",
};

export function assertBrowserOrigin(request: Request): string | NextResponse {
  const origin = request.headers.get("origin");
  const config = getBffServerConfig();
  if (!isOriginAllowed(origin, config)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return origin!;
}

export async function readJsonBody(request: Request): Promise<unknown> {
  const length = Number(request.headers.get("content-length") ?? "0");
  if (length > MAX_JSON_BYTES) {
    throw new BffRequestError(413);
  }
  const text = await request.text();
  if (text.length > MAX_JSON_BYTES) {
    throw new BffRequestError(413);
  }
  if (!text) {
    return {};
  }
  return JSON.parse(text) as unknown;
}

export function attachSessionCookie(response: NextResponse, sessionToken: string): void {
  const maxAge = 24 * 60 * 60;
  response.cookies.set(sessionCookieName(), sessionToken, sessionCookieOptions(maxAge));
}

export function clearSessionCookie(response: NextResponse): void {
  response.cookies.set(sessionCookieName(), "", clearSessionCookieOptions());
}

export async function getSessionTokenOrNull(): Promise<string | null> {
  return readSessionCookie();
}

export class BffRequestError extends Error {
  constructor(readonly status: number, message = "Request failed") {
    super(message);
    this.name = "BffRequestError";
  }
}

export function unauthorized(message = "Unauthenticated") {
  return NextResponse.json({ error: message }, { status: 401, headers: NO_STORE_HEADERS });
}