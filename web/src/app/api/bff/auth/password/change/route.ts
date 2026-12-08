import { NextResponse } from "next/server";
import { replaceBffSessionCredentials, resolveSessionView } from "@/lib/server/bff-session-service";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { sha256 } from "@/lib/server/crypto";
import { verifyCsrf } from "@/lib/server/bff-session-service";
import {
  assertBrowserOrigin,
  getSessionTokenOrNull,
  readJsonBody,
  unauthorized,
} from "@/lib/server/http/bff-route";
import { springPasswordChange, SpringApiError } from "@/lib/server/spring-api";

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
  let body: { currentPassword?: string; newPassword?: string; passkeyChallengeId?: string; passkeyAssertion?: unknown };
  try {
    body = (await readJsonBody(request)) as typeof body;
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  if (!body.newPassword) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  try {
    const tokens = await springPasswordChange(resolved.credentials.accessToken, {
      currentPassword: body.currentPassword,
      newPassword: body.newPassword,
      passkeyChallengeId: body.passkeyChallengeId,
      passkeyAssertion: body.passkeyAssertion,
    });
    const realm = resolved.view.realm === "platform" ? "platform" : "tenant";
    await replaceBffSessionCredentials(row.id, tokens, { passwordChangeRequired: false, realm });
    return NextResponse.json({ passwordChangeRequired: false, realm }, { headers: NO_STORE });
  } catch (error) {
    const status = error instanceof SpringApiError && (error.status === 400 || error.status === 401) ? error.status : 401;
    return NextResponse.json(
      { error: status === 400 ? "Validation failed" : "Authentication failed" },
      { status, headers: NO_STORE },
    );
  }
}
