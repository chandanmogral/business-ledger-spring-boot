import "server-only";
import { NextResponse } from "next/server";
import { findBffSessionByTokenHash } from "./bff-session-repository";
import { resolveSessionView, verifyCsrf, type StoredCredentials } from "./bff-session-service";
import { sha256 } from "./crypto";
import { assertBrowserOrigin, getSessionTokenOrNull, unauthorized } from "./http/bff-route";

const NO_STORE = { "Cache-Control": "no-store" };

/** A same-origin, CSRF-checked write by a signed-in user. */
export async function requireSignedInWrite(
  request: Request,
): Promise<{ origin: string; sessionId: string; credentials: StoredCredentials } | NextResponse> {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row || !verifyCsrf(row, request.headers.get("x-csrf-token"))) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  const resolved = await resolveSessionView(sessionToken, false);
  if (!resolved.credentials || !resolved.view.authenticated || !resolved.row) {
    return unauthorized();
  }
  return { origin, sessionId: resolved.row.id, credentials: resolved.credentials };
}
