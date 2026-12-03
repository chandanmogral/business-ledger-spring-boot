import { NextResponse } from "next/server";
import {
  assertBrowserOrigin,
  attachSessionCookie,
  readJsonBody,
} from "@/lib/server/http/bff-route";
import { createBffSessionAfterPasskey } from "@/lib/server/bff-session-service";
import { springInvitationOnboardVerify, springMe } from "@/lib/server/spring-api";

type VerifyBody = {
  challengeId?: string;
  attestation?: unknown;
};

export async function POST(request: Request) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const invitationToken = request.headers.get("x-invitation-token");
  if (!invitationToken?.trim()) {
    return NextResponse.json({ error: "Invalid invitation" }, { status: 400 });
  }
  let body: VerifyBody;
  try {
    body = (await readJsonBody(request)) as VerifyBody;
  } catch {
    return NextResponse.json({ error: "Invalid request" }, { status: 400 });
  }
  if (!body.challengeId || !body.attestation) {
    return NextResponse.json({ error: "Invalid invitation" }, { status: 401 });
  }
  try {
    const tokens = await springInvitationOnboardVerify(origin, invitationToken.trim(), {
      challengeId: body.challengeId,
      attestation: body.attestation,
    });
    const me = await springMe(tokens.accessToken);
    const created = await createBffSessionAfterPasskey(me, tokens);
    const response = NextResponse.json(
      {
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
      },
      {
        headers: {
          "Cache-Control": "no-store",
          "Referrer-Policy": "no-referrer",
        },
      },
    );
    attachSessionCookie(response, created.sessionToken);
    return response;
  } catch {
    return NextResponse.json({ error: "Invalid invitation" }, { status: 401 });
  }
}