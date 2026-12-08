import { NextResponse } from "next/server";
import { resolveSessionView, verifyCsrf } from "@/lib/server/bff-session-service";
import { findBffSessionByTokenHash } from "@/lib/server/bff-session-repository";
import { sha256 } from "@/lib/server/crypto";
import { assertBrowserOrigin, getSessionTokenOrNull, readJsonBody, unauthorized } from "@/lib/server/http/bff-route";
import { springPlatformUpdateOrganization, SpringApiError } from "@/lib/server/spring-api";

const NO_STORE = { "Cache-Control": "no-store" };

export async function PATCH(request: Request, context: { params: Promise<{ organizationId: string }> }) {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row || !verifyCsrf(row, request.headers.get("x-csrf-token"))) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  const resolved = await resolveSessionView(sessionToken, false);
  if (!resolved.credentials || !resolved.view.authenticated) {
    return unauthorized();
  }
  if (resolved.view.realm !== "platform") {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  const { organizationId } = await context.params;
  let raw: Record<string, unknown>;
  try {
    raw = (await readJsonBody(request)) as Record<string, unknown>;
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  if (Object.keys(raw).some((key) => key !== "name" && key !== "status")) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  try {
    const updated = await springPlatformUpdateOrganization(resolved.credentials.accessToken, organizationId, {
      name: raw.name,
      status: raw.status,
    });
    return NextResponse.json(updated, { headers: NO_STORE });
  } catch (error) {
    const status = error instanceof SpringApiError && (error.status === 400 || error.status === 403) ? error.status : 502;
    return NextResponse.json(
      { error: status === 403 ? "Forbidden" : status === 400 ? "Validation failed" : "Upstream error" },
      { status, headers: NO_STORE },
    );
  }
}
