import { NextResponse } from "next/server";
import { createBffSessionAfterPasskey } from "@/lib/server/bff-session-service";
import { assertBrowserOrigin, attachSessionCookie, readJsonBody } from "@/lib/server/http/bff-route";
import { springMe, springPasswordLogin, SpringApiError } from "@/lib/server/spring-api";

export async function POST(request: Request) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  let body: { username?: string; organizationSlug?: string; password?: string };
  try {
    body = (await readJsonBody(request)) as typeof body;
  } catch {
    return NextResponse.json({ error: "Authentication failed" }, { status: 401, headers: { "Cache-Control": "no-store" } });
  }
  if (!body.username || !body.organizationSlug || !body.password) {
    return NextResponse.json({ error: "Authentication failed" }, { status: 401, headers: { "Cache-Control": "no-store" } });
  }
  try {
    const tokens = await springPasswordLogin(origin, {
      username: body.username,
      organizationSlug: body.organizationSlug,
      password: body.password,
    });
    const me = await springMe(tokens.accessToken);
    const realm = tokens.realm === "platform" ? "platform" : "tenant";
    const created = await createBffSessionAfterPasskey(me, tokens, {
      passwordChangeRequired: tokens.passwordChangeRequired === true,
      realm,
    });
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
      passwordChangeRequired: tokens.passwordChangeRequired === true,
      realm,
    });
    response.headers.set("Cache-Control", "no-store");
    attachSessionCookie(response, created.sessionToken);
    return response;
  } catch (error) {
    const status = error instanceof SpringApiError && error.status === 429 ? 429 : 401;
    return NextResponse.json({ error: "Authentication failed" }, { status, headers: { "Cache-Control": "no-store" } });
  }
}
