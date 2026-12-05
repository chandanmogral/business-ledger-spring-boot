import "server-only";
import { NextResponse } from "next/server";
import {
  getBlockingAmbiguousWriteKey,
  isDefinitivePreCommitWriteFailure,
  recoveryClearFailedResponse,
  releaseAmbiguousWriteAfterDefinitiveFailure,
  reservePreWriteRecoverySnapshot,
  sessionRowHasUnresolvedLegacySlotOnly,
  unresolvedLegacyWriteResponse,
} from "./bff-ambiguous-write";
import { findBffSessionByTokenHash } from "./bff-session-repository";
import { resolveSessionView, verifyCsrf } from "./bff-session-service";
import { sha256 } from "./crypto";
import {
  assertBrowserOrigin,
  getSessionTokenOrNull,
  readJsonBody,
  unauthorized,
} from "./http/bff-route";
import {
  ledgerAllowedInBusinessScope,
  NO_STORE_HEADERS,
  organizationPath,
  requireBffFinancialAuth,
  type BffFinancialAuth,
} from "./bff-financial";
import { getBffServerConfig } from "./env";
import { parseSpringJsonLossless } from "./parse-spring-json";
import { springFinancialGet } from "./bff-financial";
import type { AmbiguousWriteKind } from "@/lib/ambiguous-write-recovery-types";
import { buildPreWriteRecoveryRecord } from "./financial-write-request-digest";

export type BffWriteContext = BffFinancialAuth & { idempotencyKey: string; sessionToken: string };

export function isAmbiguousRecoveryMaintenanceRequest(request: Request): boolean {
  const url = new URL(request.url);
  return url.pathname.endsWith("/ambiguous-attempt");
}

export async function requireBffFinancialWrite(
  request: Request,
  requireIdempotency = true,
): Promise<BffWriteContext | NextResponse> {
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
  const idempotencyKey = request.headers.get("idempotency-key");
  if (requireIdempotency && (!idempotencyKey || idempotencyKey.length < 8 || idempotencyKey.length > 200)) {
    return NextResponse.json({ error: "Idempotency-Key required" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  const maintenance = isAmbiguousRecoveryMaintenanceRequest(request);
  if (!maintenance && idempotencyKey) {
    if (
      (await sessionRowHasUnresolvedLegacySlotOnly(row)) &&
      row.ambiguousWriteSlotKey?.trim() === idempotencyKey.trim()
    ) {
      return unresolvedLegacyWriteResponse();
    }
    const blockingKey = await getBlockingAmbiguousWriteKey(sessionToken);
    if (blockingKey && blockingKey !== idempotencyKey.trim()) {
      return NextResponse.json(
        {
          error: "An uncertain financial write is still open for this session.",
          code: "unresolved_write_attempt",
        },
        { status: 409, headers: NO_STORE_HEADERS },
      );
    }
  }
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  const { credentials } = await resolveSessionView(sessionToken, true);
  if (!credentials) {
    return unauthorized();
  }
  return {
    ...auth,
    accessToken: credentials.accessToken,
    idempotencyKey: idempotencyKey ?? "",
    sessionToken,
  };
}

export type FinancialWriteExecution = {
  auth: BffWriteContext;
  springPath: string;
  springBody: unknown;
  bffPath: string;
  kind: AmbiguousWriteKind;
};

export async function executeSpringFinancialWrite(
  execution: FinancialWriteExecution,
): Promise<unknown | NextResponse> {
  const { auth, springPath, springBody, bffPath, kind } = execution;
  const recoveryRecord = buildPreWriteRecoveryRecord({
    kind,
    scope: auth.scope,
    bffPath,
    idempotencyKey: auth.idempotencyKey,
    springBody,
  });
  const reserved = await reservePreWriteRecoverySnapshot(auth.sessionToken, recoveryRecord);
  if (reserved instanceof Response) {
    return reserved;
  }
  const result = await springFinancialPost(auth.accessToken, springPath, springBody, auth.idempotencyKey);
  if (result instanceof Response) {
    if (isDefinitivePreCommitWriteFailure(result)) {
      const cleared = await releaseAmbiguousWriteAfterDefinitiveFailure(
        auth.sessionToken,
        auth.idempotencyKey,
        reserved.requestDigest,
      );
      if (!cleared) {
        return recoveryClearFailedResponse();
      }
    }
    return result;
  }
  return result;
}

export async function springFinancialPost(
  accessToken: string,
  path: string,
  body: unknown,
  idempotencyKey: string,
): Promise<unknown | NextResponse> {
  const { springApiBaseUrl } = getBffServerConfig();
  let response: globalThis.Response;
  try {
    response = await fetch(`${springApiBaseUrl}${path}`, {
      method: "POST",
      headers: {
        Accept: "application/json",
        "Content-Type": "application/json",
        Authorization: `Bearer ${accessToken}`,
        "Idempotency-Key": idempotencyKey,
      },
      cache: "no-store",
      body: JSON.stringify(body),
    });
  } catch {
    return NextResponse.json(
      { error: "Upstream error", code: "network_error" },
      { status: 502, headers: NO_STORE_HEADERS },
    );
  }
  if (response.status === 401) {
    return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE_HEADERS });
  }
  if (response.status === 403) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (response.status === 409) {
    return NextResponse.json(
      { error: "Conflict", code: "idempotency_conflict", message: "This idempotency key was already used with different details." },
      { status: 409, headers: NO_STORE_HEADERS },
    );
  }
  if (response.status === 400) {
    return NextResponse.json({ error: "Validation failed", code: "validation" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  if (!response.ok) {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
  const text = await response.text();
  try {
    return parseSpringJsonLossless(text);
  } catch {
    return NextResponse.json({ error: "Upstream error", code: "parse_error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
}

export async function ensureLedgerInWriteScope(
  auth: BffFinancialAuth,
  ledgerId: string,
): Promise<NextResponse | { businessId: string }> {
  const ledger = await springFinancialGet<{ businessId: string }>(
    auth.accessToken,
    organizationPath(auth.scope, `/ledgers/${ledgerId}`),
  );
  if (ledger instanceof NextResponse) {
    return ledger;
  }
  if (!ledgerAllowedInBusinessScope(ledger.businessId, auth.scope)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  return { businessId: ledger.businessId };
}

export async function readWriteJsonBody(request: Request): Promise<unknown | NextResponse> {
  try {
    return await readJsonBody(request);
  } catch {
    return NextResponse.json({ error: "Invalid request" }, { status: 400, headers: NO_STORE_HEADERS });
  }
}