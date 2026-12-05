import { jsonNoStore } from "@/lib/server/bff-financial";
import {
  clearAmbiguousWriteForSession,
  LEGACY_RECOVERY_INVALIDATED_MESSAGE,
  loadAmbiguousWriteForSession,
  loadAmbiguousWriteWithMeta,
  requireSessionForAmbiguousRead,
  saveAmbiguousWriteForSession,
  SLOT_SNAPSHOT_KEY_MISMATCH_MESSAGE,
  UNRESOLVED_LEGACY_SLOT_MESSAGE,
} from "@/lib/server/bff-ambiguous-write";
import { allowedAmbiguousSnapshotPut } from "@/lib/server/ambiguous-write-snapshot-policy";
import { validateAmbiguousWriteRecoveryRecord } from "@/lib/server/ambiguous-write-validate";
import { isAmbiguousRecoveryMaintenanceRequest, requireBffFinancialWrite } from "@/lib/server/bff-financial-write";
import { assertBrowserOrigin, readJsonBody } from "@/lib/server/http/bff-route";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

function isAbandonMaintenanceKey(idempotencyKey: string | null): boolean {
  return idempotencyKey != null && idempotencyKey.startsWith("abandon-");
}

export async function GET() {
  const auth = await requireSessionForAmbiguousRead();
  if (auth instanceof Response) {
    return auth;
  }
  const loaded = await loadAmbiguousWriteWithMeta(auth.sessionToken);
  if (loaded.slotSnapshotKeyMismatch) {
    return jsonNoStore({
      record: null,
      slotSnapshotKeyMismatch: true,
      unresolvedLegacySlot: loaded.unresolvedLegacySlot,
      message: SLOT_SNAPSHOT_KEY_MISMATCH_MESSAGE,
    });
  }
  if (loaded.legacyRecoveryInvalidated) {
    return jsonNoStore({
      record: null,
      legacyRecoveryInvalidated: true,
      unresolvedLegacySlot: loaded.unresolvedLegacySlot,
      message: LEGACY_RECOVERY_INVALIDATED_MESSAGE,
    });
  }
  if (loaded.unresolvedLegacySlot && !loaded.record) {
    return jsonNoStore({
      record: null,
      unresolvedLegacySlot: loaded.unresolvedLegacySlot,
      message: UNRESOLVED_LEGACY_SLOT_MESSAGE,
    });
  }
  if (!loaded.record) {
    return jsonNoStore({ record: null });
  }
  return jsonNoStore({ record: loaded.record });
}

export async function PUT(request: Request) {
  const auth = await requireBffFinancialWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const origin = assertBrowserOrigin(request);
  if (origin instanceof Response) {
    return origin;
  }
  const session = await requireSessionForAmbiguousRead();
  if (session instanceof Response) {
    return session;
  }
  const metaBeforePut = await loadAmbiguousWriteWithMeta(session.sessionToken);
  if (metaBeforePut.unresolvedLegacySlot && !metaBeforePut.record) {
    return jsonNoStore(
      {
        error:
          "An uncertain write is reserved for this session but the original request is unknown. Check commit status and abandon before saving a snapshot.",
        code: "unresolved_legacy_write",
      },
      409,
    );
  }
  let body: unknown;
  try {
    body = await readJsonBody(request);
  } catch {
    return jsonNoStore({ error: "Invalid request" }, 400);
  }
  const validationError = validateAmbiguousWriteRecoveryRecord(body, auth.scope);
  if (validationError) {
    return jsonNoStore({ error: "Validation failed", code: "validation", message: validationError }, 400);
  }
  const record = body as AmbiguousWriteRecoveryRecord;
  const existing = await loadAmbiguousWriteForSession(session.sessionToken);
  if (existing && !allowedAmbiguousSnapshotPut(existing, record)) {
    return jsonNoStore(
      {
        error: "An uncertain financial write is still open for this session.",
        code: "unresolved_write_attempt",
      },
      409,
    );
  }
  const saved = await saveAmbiguousWriteForSession(session.sessionToken, session.sessionId, {
    ...record,
    version: 1,
  });
  if (!saved) {
    return jsonNoStore({ error: "Could not save recovery snapshot" }, 503);
  }
  return jsonNoStore({ ok: true });
}

export async function DELETE(request: Request) {
  const auth = await requireBffFinancialWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  if (!isAmbiguousRecoveryMaintenanceRequest(request)) {
    return jsonNoStore({ error: "Invalid request" }, 400);
  }
  const session = await requireSessionForAmbiguousRead();
  if (session instanceof Response) {
    return session;
  }
  const reqKey = request.headers.get("idempotency-key");
  const meta = await loadAmbiguousWriteWithMeta(session.sessionToken);
  const existing = meta.record;
  const legacySlotKey = meta.unresolvedLegacySlot?.idempotencyKey;
  const boundKey = existing?.frozen.idempotencyKey ?? legacySlotKey;
  if (
    boundKey &&
    reqKey &&
    !isAbandonMaintenanceKey(reqKey) &&
    reqKey.trim() !== boundKey
  ) {
    return jsonNoStore(
      {
        error: "An uncertain financial write is still open for this session.",
        code: "unresolved_write_attempt",
      },
      409,
    );
  }
  const clearKey =
    existing && reqKey && !isAbandonMaintenanceKey(reqKey)
      ? reqKey.trim()
      : boundKey;
  const cleared = await clearAmbiguousWriteForSession(session.sessionToken, clearKey);
  if (!cleared) {
    return jsonNoStore(
      { error: "Could not clear recovery snapshot", code: "recovery_clear_failed" },
      503,
    );
  }
  return jsonNoStore({ ok: true });
}