import { NextResponse } from "next/server";
import {
  PLATFORM_NO_STORE,
  platformErrorResponse,
  requirePlatformAccessToken,
  sanitizeCreateOrganizationBody,
} from "@/lib/server/bff-platform";
import { readJsonBody } from "@/lib/server/http/bff-route";
import { springPlatformCreateOrganization, springPlatformOrganizations } from "@/lib/server/spring-api";

export async function GET(request: Request) {
  const auth = await requirePlatformAccessToken(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  try {
    const rows = await springPlatformOrganizations(auth);
    return NextResponse.json(rows, { headers: PLATFORM_NO_STORE });
  } catch (error) {
    return platformErrorResponse(error);
  }
}

/**
 * Registers an organization and its first administrator. The body is allowlisted at every level; the password is
 * forwarded once to the API and never logged, stored or returned. Password confirmation never reaches this route.
 */
export async function POST(request: Request) {
  const auth = await requirePlatformAccessToken(request, true);
  if (auth instanceof Response) {
    return auth;
  }
  let raw: unknown;
  try {
    raw = await readJsonBody(request);
  } catch {
    return NextResponse.json({ error: "Validation failed", code: "VALIDATION_FAILED" }, { status: 400, headers: PLATFORM_NO_STORE });
  }
  const body = sanitizeCreateOrganizationBody(raw);
  if (!body) {
    return NextResponse.json({ error: "Validation failed", code: "VALIDATION_FAILED" }, { status: 400, headers: PLATFORM_NO_STORE });
  }
  try {
    const created = await springPlatformCreateOrganization(auth, body);
    return NextResponse.json(created, { status: 201, headers: PLATFORM_NO_STORE });
  } catch (error) {
    return platformErrorResponse(error);
  }
}
