import { NextResponse } from "next/server";
import { resolveSessionView, verifyCsrf } from "@/lib/server/bff-session-service";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { sha256 } from "@/lib/server/crypto";
import { assertBrowserOrigin, getSessionTokenOrNull, readJsonBody, unauthorized } from "@/lib/server/http/bff-route";
import { springPlatformCreateOrganization, springPlatformOrganizations, SpringApiError } from "@/lib/server/spring-api";

const NO_STORE = { "Cache-Control": "no-store" };

async function platformSession(request: Request, write: boolean) {
  if (write) {
    const origin = assertBrowserOrigin(request);
    if (origin instanceof NextResponse) {
      return origin;
    }
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return unauthorized();
  }
  if (write && !verifyCsrf(row, request.headers.get("x-csrf-token"))) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  const resolved = await resolveSessionView(sessionToken, false);
  if (!resolved.credentials || !resolved.view.authenticated) {
    return unauthorized();
  }
  if (resolved.view.realm !== "platform") {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  return resolved.credentials.accessToken;
}

export async function GET(request: Request) {
  const auth = await platformSession(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  try {
    const rows = await springPlatformOrganizations(auth);
    return NextResponse.json(rows, { headers: NO_STORE });
  } catch (error) {
    const status = error instanceof SpringApiError && error.status === 403 ? 403 : 502;
    return NextResponse.json({ error: status === 403 ? "Forbidden" : "Upstream error" }, { status, headers: NO_STORE });
  }
}

export async function POST(request: Request) {
  const auth = await platformSession(request, true);
  if (auth instanceof Response) {
    return auth;
  }
  let raw: Record<string, unknown>;
  try {
    raw = (await readJsonBody(request)) as Record<string, unknown>;
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  const body = {
    name: raw.name,
    slug: raw.slug,
    adminEmail: raw.adminEmail,
    adminDisplayName: raw.adminDisplayName,
  };
  if (Object.keys(raw).some((key) => !["name", "slug", "adminEmail", "adminDisplayName"].includes(key))) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  try {
    const created = await springPlatformCreateOrganization(auth, body);
    return NextResponse.json(created, { headers: NO_STORE });
  } catch (error) {
    const status = error instanceof SpringApiError && (error.status === 400 || error.status === 403) ? error.status : 502;
    return NextResponse.json(
      { error: status === 403 ? "Forbidden" : status === 400 ? "Validation failed" : "Upstream error" },
      { status, headers: NO_STORE },
    );
  }
}
