import { NextResponse } from "next/server";
import { invalidRequest, requireSignedInRead, sanitizeProfileBody, springAccountCall } from "@/lib/server/bff-account";
import { requireSignedInWrite } from "@/lib/server/bff-signed-in";
import { readJsonBody } from "@/lib/server/http/bff-route";

/** The signed-in user's own account details. */
export async function GET() {
  const accessToken = await requireSignedInRead();
  if (accessToken instanceof NextResponse) {
    return accessToken;
  }
  return springAccountCall(accessToken, "GET", "/api/v1/me/profile");
}

/** Name, phones and postal address. Email and username are rejected: they are not self-service. */
export async function PUT(request: Request) {
  const auth = await requireSignedInWrite(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  let body: Record<string, unknown> | null;
  try {
    body = sanitizeProfileBody(await readJsonBody(request));
  } catch {
    return invalidRequest();
  }
  if (!body) {
    return invalidRequest();
  }
  return springAccountCall(auth.credentials.accessToken, "PUT", "/api/v1/me/profile", body);
}
