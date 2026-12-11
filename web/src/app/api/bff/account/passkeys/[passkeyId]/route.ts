import { NextResponse } from "next/server";
import {
  UUID_PATTERN,
  invalidRequest,
  sanitizePasskeyRenameBody,
  sanitizePasskeyRevokeBody,
  springAccountCall,
} from "@/lib/server/bff-account";
import { requireSignedInWrite } from "@/lib/server/bff-signed-in";
import { readJsonBody } from "@/lib/server/http/bff-route";

type RouteContext = { params: Promise<{ passkeyId: string }> };

async function readTarget(request: Request, context: RouteContext) {
  const auth = await requireSignedInWrite(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  const { passkeyId } = await context.params;
  if (!UUID_PATTERN.test(passkeyId)) {
    return invalidRequest();
  }
  let raw: unknown;
  try {
    raw = await readJsonBody(request);
  } catch {
    return invalidRequest();
  }
  return { auth, passkeyId, raw };
}

/** Renames one of the caller's passkeys. */
export async function PATCH(request: Request, context: RouteContext) {
  const target = await readTarget(request, context);
  if (target instanceof NextResponse) {
    return target;
  }
  const body = sanitizePasskeyRenameBody(target.raw);
  if (!body) {
    return invalidRequest();
  }
  return springAccountCall(target.auth.credentials.accessToken, "PATCH", `/api/v1/auth/passkeys/${target.passkeyId}`, body);
}

/** Removes one of the caller's passkeys after a fresh passkey check; the API refuses to remove the last one. */
export async function DELETE(request: Request, context: RouteContext) {
  const target = await readTarget(request, context);
  if (target instanceof NextResponse) {
    return target;
  }
  const body = sanitizePasskeyRevokeBody(target.raw);
  if (!body) {
    return invalidRequest();
  }
  return springAccountCall(target.auth.credentials.accessToken, "DELETE", `/api/v1/auth/passkeys/${target.passkeyId}`, body);
}
