import { NextResponse } from "next/server";
import { resolveSessionView } from "@/lib/server/bff-session-service";
import { getSessionTokenOrNull, unauthorized } from "@/lib/server/http/bff-route";
import { normalizeAccessContext } from "@/lib/server/access-context";
import { springAccessContext } from "@/lib/server/spring-api";

export async function GET() {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const { view, credentials } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !credentials) {
    return unauthorized();
  }
  try {
    const context = normalizeAccessContext(await springAccessContext(credentials.accessToken));
    return NextResponse.json(context, {
      headers: {
        "Cache-Control": "no-store",
      },
    });
  } catch {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }
}