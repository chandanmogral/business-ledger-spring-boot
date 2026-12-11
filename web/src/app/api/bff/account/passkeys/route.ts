import { NextResponse } from "next/server";
import { requireSignedInRead, springAccountCall } from "@/lib/server/bff-account";

/** The signed-in user's active passkeys: id, label and dates only, never key material. */
export async function GET() {
  const accessToken = await requireSignedInRead();
  if (accessToken instanceof NextResponse) {
    return accessToken;
  }
  return springAccountCall(accessToken, "GET", "/api/v1/auth/passkeys");
}
