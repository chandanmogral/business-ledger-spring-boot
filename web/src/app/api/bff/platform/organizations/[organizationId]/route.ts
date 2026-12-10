import { NextResponse } from "next/server";
import {
  PLATFORM_NO_STORE,
  platformErrorResponse,
  requirePlatformAccessToken,
  sanitizeUpdateDetailsBody,
} from "@/lib/server/bff-platform";
import { readJsonBody } from "@/lib/server/http/bff-route";
import {
  springPlatformOrganization,
  springPlatformUpdateOrganization,
  springPlatformUpdateOrganizationDetails,
} from "@/lib/server/spring-api";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

type RouteContext = { params: Promise<{ organizationId: string }> };

function invalid() {
  return NextResponse.json({ error: "Validation failed", code: "VALIDATION_FAILED" }, { status: 400, headers: PLATFORM_NO_STORE });
}

async function readOrganizationId(context: RouteContext): Promise<string | null> {
  const { organizationId } = await context.params;
  return UUID.test(organizationId) ? organizationId : null;
}

/** One organization with its primary administrator's contact details. */
export async function GET(request: Request, context: RouteContext) {
  const auth = await requirePlatformAccessToken(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  const organizationId = await readOrganizationId(context);
  if (!organizationId) {
    return invalid();
  }
  try {
    return NextResponse.json(await springPlatformOrganization(auth, organizationId), { headers: PLATFORM_NO_STORE });
  } catch (error) {
    return platformErrorResponse(error);
  }
}

/** Edits address, billing and the administrator's contact details. Name, slug and username are rejected. */
export async function PUT(request: Request, context: RouteContext) {
  const auth = await requirePlatformAccessToken(request, true);
  if (auth instanceof Response) {
    return auth;
  }
  const organizationId = await readOrganizationId(context);
  if (!organizationId) {
    return invalid();
  }
  let body: Record<string, unknown> | null;
  try {
    body = sanitizeUpdateDetailsBody(await readJsonBody(request));
  } catch {
    return invalid();
  }
  if (!body) {
    return invalid();
  }
  try {
    const updated = await springPlatformUpdateOrganizationDetails(auth, organizationId, body);
    return NextResponse.json(updated, { headers: PLATFORM_NO_STORE });
  } catch (error) {
    return platformErrorResponse(error);
  }
}

/** Reversible suspend/reactivate only. Permanent block has its own route and cannot be undone here. */
export async function PATCH(request: Request, context: RouteContext) {
  const auth = await requirePlatformAccessToken(request, true);
  if (auth instanceof Response) {
    return auth;
  }
  const organizationId = await readOrganizationId(context);
  if (!organizationId) {
    return invalid();
  }
  let raw: Record<string, unknown>;
  try {
    raw = (await readJsonBody(request)) as Record<string, unknown>;
  } catch {
    return invalid();
  }
  if (
    typeof raw !== "object" ||
    raw === null ||
    Object.keys(raw).some((key) => key !== "status") ||
    (raw.status !== "ACTIVE" && raw.status !== "SUSPENDED")
  ) {
    return invalid();
  }
  try {
    const updated = await springPlatformUpdateOrganization(auth, organizationId, { status: raw.status });
    return NextResponse.json(updated, { headers: PLATFORM_NO_STORE });
  } catch (error) {
    return platformErrorResponse(error);
  }
}
