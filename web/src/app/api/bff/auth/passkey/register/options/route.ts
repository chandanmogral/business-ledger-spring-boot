import { NextResponse } from "next/server";
import { requireSignedInWrite } from "@/lib/server/bff-signed-in";
import { springPasskeyRegisterOptions } from "@/lib/server/spring-api";

const NO_STORE = { "Cache-Control": "no-store" };

/** Starts adding a passkey to the signed-in account. */
export async function POST(request: Request) {
  const auth = await requireSignedInWrite(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  try {
    const options = await springPasskeyRegisterOptions(auth.credentials.accessToken, auth.origin);
    return NextResponse.json(options, { headers: NO_STORE });
  } catch {
    return NextResponse.json({ error: "Passkey setup failed" }, { status: 400, headers: NO_STORE });
  }
}
