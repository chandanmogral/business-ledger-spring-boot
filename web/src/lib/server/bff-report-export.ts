import "server-only";
import { NextResponse } from "next/server";
import { assertBrowserOrigin, getSessionTokenOrNull, unauthorized } from "./http/bff-route";
import { findBffSessionByTokenHash } from "./bff-session-repository";
import { verifyCsrf } from "./bff-session-service";
import { sha256 } from "./crypto";
import {
  ledgerAllowedInBusinessScope,
  NO_STORE_HEADERS,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
  type BffFinancialAuth,
} from "./bff-financial";
import { getBffServerConfig } from "./env";
import { parseSpringJsonLossless } from "./parse-spring-json";
import { isUuid, parseExportCreateBody, type ExportCreateBody } from "@/lib/reports/export-contract";

export type ExportWriteContext = BffFinancialAuth & { idempotencyKey: string };

export async function requireBffExportWrite(request: Request): Promise<ExportWriteContext | NextResponse> {
  const origin = assertBrowserOrigin(request);
  if (origin instanceof NextResponse) {
    return origin;
  }
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return unauthorized();
  }
  const csrf = request.headers.get("x-csrf-token");
  if (!verifyCsrf(row, csrf)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  const idempotencyKey = request.headers.get("idempotency-key")?.trim() ?? "";
  if (idempotencyKey.length < 8 || idempotencyKey.length > 200) {
    return NextResponse.json({ error: "Idempotency-Key required" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  return { ...auth, idempotencyKey };
}

export async function authorizeExportCreate(
  auth: BffFinancialAuth,
  body: ExportCreateBody,
): Promise<NextResponse | null> {
  const org = auth.accessContext.organizations.find((item) => item.organizationId === auth.scope.organizationId);
  const requested = body.parameters.businessIds ?? [];
  const selected = [...auth.scope.businessIds].sort();
  const sameScope =
    requested.length === selected.length && requested.every((businessId, index) => businessId === selected[index]);
  if (!sameScope) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (requested.length > 0) {
    const allowed = new Set(org?.businesses.map((business) => business.businessId) ?? []);
    if (requested.some((businessId) => !allowed.has(businessId))) {
      return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
    }
  }
  if (body.reportType === "ORG_ACTIVITY" && org?.orgRole !== "ORG_ADMIN") {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (!body.parameters.ledgerId) {
    return null;
  }
  const ledger = await springFinancialGet<{ businessId?: string }>(
    auth.accessToken,
    organizationPath(auth.scope, `/ledgers/${body.parameters.ledgerId}`),
  );
  if (ledger instanceof NextResponse) {
    return ledger;
  }
  if (!ledgerAllowedInBusinessScope(ledger.businessId, auth.scope)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return null;
}

export function readExportCreateBody(input: unknown): ExportCreateBody | NextResponse {
  const parsed = parseExportCreateBody(input);
  if (!parsed.ok) {
    return NextResponse.json({ error: parsed.error }, { status: 400, headers: NO_STORE_HEADERS });
  }
  return parsed.body;
}

export function exportIdOrReject(exportId: string): NextResponse | null {
  if (!isUuid(exportId)) {
    return NextResponse.json({ error: "Not found" }, { status: 404, headers: NO_STORE_HEADERS });
  }
  return null;
}

export async function springExportPost(accessToken: string, path: string, body: unknown, idempotencyKey: string) {
  const { springApiBaseUrl } = getBffServerConfig();
  const response = await fetch(`${springApiBaseUrl}${path}`, {
    method: "POST",
    headers: {
      Accept: "application/json",
      "Content-Type": "application/json",
      Authorization: `Bearer ${accessToken}`,
      "Idempotency-Key": idempotencyKey,
    },
    body: JSON.stringify(body),
    cache: "no-store",
  });
  return mapSpringExportResponse(response);
}

export async function mapSpringExportResponse(response: Response): Promise<unknown | NextResponse> {
  if (response.status === 401) {
    return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE_HEADERS });
  }
  if (response.status === 403) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (response.status === 409) {
    return NextResponse.json(
      { error: "Conflict", code: "idempotency_conflict" },
      { status: 409, headers: NO_STORE_HEADERS },
    );
  }
  if (response.status === 400) {
    return NextResponse.json(
      { error: "Export request was rejected", code: "validation_failed" },
      { status: 400, headers: NO_STORE_HEADERS },
    );
  }
  if (!response.ok) {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
  const text = await response.text();
  try {
    return parseSpringJsonLossless(text);
  } catch {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
}

export function safeAttachmentDisposition(upstream: string | null, exportId: string): string {
  if (upstream && /^attachment;\s*filename="[A-Za-z0-9._-]+"$/.test(upstream)) {
    return upstream;
  }
  return `attachment; filename="export-${exportId}.csv"`;
}
