import { NextResponse } from "next/server";
import { resolveSessionView } from "@/lib/server/bff-session-service";
import { getSessionTokenOrNull, unauthorized } from "@/lib/server/http/bff-route";

export async function GET() {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const { view } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated) {
    return NextResponse.json(view, { status: 401 });
  }
  return NextResponse.json(view);
}