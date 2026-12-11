import { NextResponse } from "next/server";
import { requireSignedInWrite } from "@/lib/server/bff-signed-in";
import { updateSessionFlags } from "@/lib/server/bff-session-service";
import { readJsonBody } from "@/lib/server/http/bff-route";
import { springPasskeyRegisterVerify } from "@/lib/server/spring-api";

const NO_STORE = { "Cache-Control": "no-store" };

/** Finishes adding a passkey to the signed-in account. */
export async function POST(request: Request) {
  const auth = await requireSignedInWrite(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  let body: { challengeId?: unknown; attestation?: unknown };
  try {
    body = (await readJsonBody(request)) as typeof body;
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  if (typeof body?.challengeId !== "string" || !body.attestation || typeof body.attestation !== "object") {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  try {
    await springPasskeyRegisterVerify(auth.credentials.accessToken, auth.origin, {
      challengeId: body.challengeId,
      attestation: body.attestation,
    });
  } catch {
    return NextResponse.json({ error: "Passkey setup failed" }, { status: 400, headers: NO_STORE });
  }
  await updateSessionFlags(auth.sessionId, auth.credentials, { passkeyPromptSkipped: true });
  return NextResponse.json({ status: "REGISTERED" }, { headers: NO_STORE });
}
