import { NextResponse } from "next/server";
import { normalizeAccessContext, validateScopeSelection } from "@/lib/server/access-context";
import { resolveSessionView } from "@/lib/server/bff-session-service";
import { getSessionTokenOrNull, readJsonBody, unauthorized } from "@/lib/server/http/bff-route";
import { springAccessContext } from "@/lib/server/spring-api";

type ScopeBody = {
  organizationId?: string | null;
  businessIds?: string[];
};

export async function POST(request: Request) {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const { view, credentials } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !credentials) {
    return unauthorized();
  }
  let body: ScopeBody;
  try {
    body = (await readJsonBody(request)) as ScopeBody;
  } catch {
    return NextResponse.json({ error: "Invalid request" }, { status: 400 });
  }
  try {
    const context = normalizeAccessContext(await springAccessContext(credentials.accessToken));
    const validated = validateScopeSelection(context, {
      organizationId: body.organizationId ?? null,
      businessIds: Array.isArray(body.businessIds) ? body.businessIds : [],
    });
    if (!validated.ok) {
      const status = validated.reason === "forbidden" ? 403 : 400;
      return NextResponse.json({ error: "Forbidden", valid: false }, { status });
    }
    return NextResponse.json(
      {
        valid: true,
        scope: validated.scope,
        effectiveCapabilities: validated.effectiveCapabilities,
      },
      {
        headers: {
          "Cache-Control": "no-store",
        },
      },
    );
  } catch {
    return NextResponse.json({ error: "Forbidden", valid: false }, { status: 403 });
  }
}