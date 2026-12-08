import { NextResponse } from "next/server";
import { dismissPasswordReminder, resolveSessionView, verifyCsrf } from "@/lib/server/bff-session-service";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { sha256 } from "@/lib/server/crypto";
import { assertBrowserOrigin, getSessionTokenOrNull, unauthorized } from "@/lib/server/http/bff-route";

const NO_STORE = { "Cache-Control": "no-store" };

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
  if (!row || !verifyCsrf(row, request.headers.get("x-csrf-token"))) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  const resolved = await resolveSessionView(sessionToken, false);
  if (!resolved.credentials || !resolved.view.authenticated) {
    return unauthorized();
  }
  await dismissPasswordReminder(row.id, resolved.credentials);
  return NextResponse.json(
    { passwordChangeRequired: resolved.credentials.passwordChangeRequired === true, passwordReminderDismissed: true },
    { headers: NO_STORE },
  );
}
