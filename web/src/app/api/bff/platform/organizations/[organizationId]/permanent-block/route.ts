import { NextResponse } from "next/server";
import {
  PLATFORM_NO_STORE,
  platformErrorResponse,
  requirePlatformAccessToken,
  sanitizePermanentBlockBody,
} from "@/lib/server/bff-platform";
import { readJsonBody } from "@/lib/server/http/bff-route";
import { springPlatformPermanentlyBlockOrganization } from "@/lib/server/spring-api";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Irreversible. The API requires the organization's slug as confirmation and has no unblock endpoint. */
export async function POST(request: Request, context: { params: Promise<{ organizationId: string }> }) {
  const auth = await requirePlatformAccessToken(request, true);
  if (auth instanceof Response) {
    return auth;
  }
  const { organizationId } = await context.params;
  if (!UUID.test(organizationId)) {
    return NextResponse.json({ error: "Validation failed", code: "VALIDATION_FAILED" }, { status: 400, headers: PLATFORM_NO_STORE });
  }
  let body: ReturnType<typeof sanitizePermanentBlockBody>;
  try {
    body = sanitizePermanentBlockBody(await readJsonBody(request));
  } catch {
    body = null;
  }
  if (!body) {
    return NextResponse.json({ error: "Validation failed", code: "VALIDATION_FAILED" }, { status: 400, headers: PLATFORM_NO_STORE });
  }
  try {
    const blocked = await springPlatformPermanentlyBlockOrganization(auth, organizationId, body);
    return NextResponse.json(blocked, { headers: PLATFORM_NO_STORE });
  } catch (error) {
    return platformErrorResponse(error);
  }
}
