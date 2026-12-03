import { NextResponse } from "next/server";
import { newOpaqueToken, sha256 } from "@/lib/server/crypto";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { getDbPool } from "@/lib/server/db";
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
  await getDbPool().query(`UPDATE app.web_bff_session SET csrf_token_hash = $2 WHERE id = $1`, [
    row.id,
    sha256(csrfToken),
  ]);
  return NextResponse.json({ csrfToken });
}