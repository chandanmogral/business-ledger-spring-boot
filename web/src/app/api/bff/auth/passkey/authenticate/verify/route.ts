import { NextResponse } from "next/server";
import {
  assertBrowserOrigin,
  attachSessionCookie,
  readJsonBody,
} from "@/lib/server/http/bff-route";
import { createBffSessionAfterPasskey } from "@/lib/server/bff-session-service";
import { springMe, springPasskeyAuthenticateVerify } from "@/lib/server/spring-api";

type VerifyBody = {
  challengeId?: string;
  assertion?: unknown;
};

export async function POST(request: Request) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  let body: VerifyBody;
  try {
    body = (await readJsonBody(request)) as VerifyBody;
  } catch {
    return NextResponse.json({ error: "Invalid request" }, { status: 400 });
  }
  if (!body.challengeId || !body.assertion) {
    return NextResponse.json({ error: "Authentication failed" }, { status: 401 });
  }
  try {
    const tokens = await springPasskeyAuthenticateVerify(origin, {
      challengeId: body.challengeId,
      assertion: body.assertion,
    });
    const me = await springMe(tokens.accessToken);
    const created = await createBffSessionAfterPasskey(me, tokens);
    const response = NextResponse.json({
      authenticated: true,
      user: {
        userId: me.userId,
        loginEmail: me.loginEmail,
        displayName: me.displayName,
        status: me.status,
      },
      csrfToken: created.csrfToken,
      absoluteExpiresAt: created.absoluteExpiresAt,
      idleExpiresAt: created.idleExpiresAt,
    });
    attachSessionCookie(response, created.sessionToken);
    return response;
  } catch {
    return NextResponse.json({ error: "Authentication failed" }, { status: 401 });
  }
}