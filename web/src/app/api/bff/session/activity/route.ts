import { NextResponse } from "next/server";
import { resolveSessionView, verifyCsrf } from "@/lib/server/bff-session-service";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { sha256 } from "@/lib/server/crypto";
import {
  assertBrowserOrigin,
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
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return unauthorized();
  }
  const csrf = request.headers.get("x-csrf-token");
  if (!verifyCsrf(row, csrf)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
  const { view } = await resolveSessionView(sessionToken, true);
  if (!view.authenticated) {
    return NextResponse.json(view, { status: 401 });
  }
  return NextResponse.json({ ok: true, idleExpiresAt: view.idleExpiresAt });
}