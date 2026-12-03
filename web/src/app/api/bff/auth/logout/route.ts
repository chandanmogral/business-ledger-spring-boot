import { NextResponse } from "next/server";
import { logoutSession, resolveSessionView, verifyCsrf } from "@/lib/server/bff-session-service";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { sha256 } from "@/lib/server/crypto";
import {
  assertBrowserOrigin,
  clearSessionCookie,
  getSessionTokenOrNull,
  unauthorized,
} from "@/lib/server/http/bff-route";

export async function POST(request: Request) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    const response = unauthorized();
    clearSessionCookie(response);
    return response;
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    const response = unauthorized();
    clearSessionCookie(response);
    return response;
  }
  const csrf = request.headers.get("x-csrf-token");
  if (!verifyCsrf(row, csrf)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const { row: activeRow, credentials } = await resolveSessionView(sessionToken, false);
  if (!activeRow || !credentials) {
    const response = NextResponse.json({ authenticated: false }, { status: 401 });
    clearSessionCookie(response);
    return response;
  }
  await logoutSession(sessionToken, credentials, activeRow);
  const response = NextResponse.json({ authenticated: false });
  clearSessionCookie(response);
  return response;
}