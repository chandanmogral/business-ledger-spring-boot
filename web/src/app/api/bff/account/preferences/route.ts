import { NextResponse } from "next/server";
import {
  ACCOUNT_NO_STORE,
  invalidRequest,
  requireSignedInRead,
  sanitizePreferencesBody,
  springAccountCall,
} from "@/lib/server/bff-account";
import { requireSignedInWrite } from "@/lib/server/bff-signed-in";
import { readJsonBody } from "@/lib/server/http/bff-route";

/** The account-level reminder and walkthrough flags, from the signed-in user's /me. */
export async function GET() {
  const accessToken = await requireSignedInRead();
  if (accessToken instanceof NextResponse) {
    return accessToken;
  }
  const me = await springAccountCall(accessToken, "GET", "/api/v1/me");
  if (!me.ok) {
    return me;
  }
  const body = (await me.json()) as { onboarding?: unknown };
  return NextResponse.json(body.onboarding ?? {}, { headers: ACCOUNT_NO_STORE });
}

/** Account-level reminders and walkthrough: true turns a flag on, false turns it off. */
export async function PATCH(request: Request) {
  const auth = await requireSignedInWrite(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  let body: Record<string, unknown> | null;
  try {
    body = sanitizePreferencesBody(await readJsonBody(request));
  } catch {
    return invalidRequest();
  }
  if (!body) {
    return invalidRequest();
  }
  return springAccountCall(auth.credentials.accessToken, "POST", "/api/v1/me/onboarding", body);
}
