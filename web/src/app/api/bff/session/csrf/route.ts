import { NextResponse } from "next/server";
import { newOpaqueToken, sha256 } from "@/lib/server/crypto";
import { findBffSessionByTokenHash, updateBffSessionCsrfToken } from "@/lib/server/bff-session-repository";
import { getSessionTokenOrNull, unauthorized } from "@/lib/server/http/bff-route";

export async function GET() {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return unauthorized();
  }
  const csrfToken = newOpaqueToken();
  await updateBffSessionCsrfToken(row.id, sha256(csrfToken));
  return NextResponse.json({ csrfToken });
}