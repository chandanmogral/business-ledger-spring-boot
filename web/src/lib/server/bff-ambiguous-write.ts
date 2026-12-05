import "server-only";
import { NextResponse } from "next/server";
import type { AmbiguousWriteRecoveryRecord } from "../ambiguous-write-recovery-types";
import type { BffSessionRow } from "./bff-session-repository";
import {
  casBackfillAmbiguousWriteRequestDigest,
  casClearAmbiguousWriteCiphertextIfUnchanged,
  casClearAmbiguousWriteLegacyV16Slot,
  casClearAmbiguousWriteState,
  casUpdateAmbiguousWriteCiphertext,
  findAmbiguousWriteColumnsBySessionId,
  isAmbiguousWriteStateEmpty,
  reserveAndPersistAmbiguousWrite,
  updateAmbiguousWriteCiphertext,
} from "./bff-session-repository";
import { resolveSessionView } from "./bff-session-service";
import { decryptAesGcm, encryptAesGcm } from "./crypto";
import { decodeSessionKey } from "./crypto";
import { getBffServerConfig } from "./env";
import { NO_STORE_HEADERS } from "./bff-financial";
import { getSessionTokenOrNull, unauthorized } from "./http/bff-route";
import { sha256 } from "./crypto";
import { findBffSessionByTokenHash } from "./bff-session-repository";
import { financialWriteRequestDigest } from "./financial-write-request-digest";

const AMBIGUOUS_WRITE_AAD_PREFIX = "ambiguous-write-v1:";
const ENVELOPE_MAGIC = 0x01;
const ENVELOPE_FORMAT_SESSION_BOUND = 0x01;

export const LEGACY_RECOVERY_INVALIDATED_MESSAGE =
  "A prior recovery snapshot could not be verified for this session. Check ledger history; automatic recovery is unavailable.";

export const UNRESOLVED_LEGACY_SLOT_MESSAGE =
  "An uncertain write is still reserved for this session. Check whether it committed before retrying or abandoning.";

export const SLOT_SNAPSHOT_KEY_MISMATCH_MESSAGE =
  "Recovery data for this session could not be reconciled safely. Check ledger history and idempotency status before abandoning.";

export type AmbiguousWriteRecoveryLoadResult = {
  record: AmbiguousWriteRecoveryRecord | null;
  legacyRecoveryInvalidated: boolean;
  unresolvedLegacySlot?: { idempotencyKey: string };
  slotSnapshotKeyMismatch?: boolean;
};

export function ambiguousWriteAad(sessionId: string): Buffer {
  return Buffer.from(`${AMBIGUOUS_WRITE_AAD_PREFIX}${sessionId}`, "utf8");
}

export type DecryptAmbiguousCiphertextResult =
  | { status: "ok"; record: AmbiguousWriteRecoveryRecord }
  | { status: "legacy_unbound" }
  | { status: "invalid" };

function isSessionBoundEnvelope(ciphertext: Buffer): boolean {
  return (
    ciphertext.length >= 2 &&
    ciphertext[0] === ENVELOPE_MAGIC &&
    ciphertext[1] === ENVELOPE_FORMAT_SESSION_BOUND
  );
}

export function encryptAmbiguousRecoveryCiphertext(
  record: AmbiguousWriteRecoveryRecord,
  sessionId: string,
): Buffer {
  const key = decodeSessionKey(getBffServerConfig().sessionEncryptionKeyBase64);
  const inner = encryptAesGcm(JSON.stringify(record), key, ambiguousWriteAad(sessionId));
  return Buffer.concat([Buffer.from([ENVELOPE_MAGIC, ENVELOPE_FORMAT_SESSION_BOUND]), inner]);
}

export function decryptAmbiguousCiphertext(
  ciphertext: Buffer,
  sessionId: string,
): DecryptAmbiguousCiphertextResult {
  if (!isSessionBoundEnvelope(ciphertext)) {
    return { status: "legacy_unbound" };
  }
  const key = decodeSessionKey(getBffServerConfig().sessionEncryptionKeyBase64);
  const inner = ciphertext.subarray(2);
  try {
    const json = decryptAesGcm(inner, key, ambiguousWriteAad(sessionId));
    return { status: "ok", record: JSON.parse(json) as AmbiguousWriteRecoveryRecord };
  } catch {
    return { status: "invalid" };
  }
}

type ObservedAmbiguousWriteColumns = {
  ciphertext: Buffer | null;
  slotKey: string | null;
  requestDigest: string | null;
};

function observedAmbiguousColumns(row: BffSessionRow): ObservedAmbiguousWriteColumns {
  return {
    ciphertext: row.ambiguousWriteCiphertext,
    slotKey: row.ambiguousWriteSlotKey,
    requestDigest: row.ambiguousWriteRequestDigest,
  };
}

const MAX_LEGACY_CIPHERTEXT_REVALIDATE = 2;

async function loadRecordFromRow(
  sessionId: string,
  observed: ObservedAmbiguousWriteColumns,
  revalidateDepth = 0,
): Promise<{ record: AmbiguousWriteRecoveryRecord | null; legacyInvalidated: boolean }> {
  const { ciphertext, slotKey, requestDigest } = observed;
  if (!ciphertext) {
    return { record: null, legacyInvalidated: false };
  }
  const decoded = decryptAmbiguousCiphertext(ciphertext, sessionId);
  if (decoded.status === "ok") {
    return { record: decoded.record, legacyInvalidated: false };
  }
  if (decoded.status === "legacy_unbound") {
    const cleared = await casClearAmbiguousWriteCiphertextIfUnchanged(
      sessionId,
      ciphertext,
      slotKey,
      requestDigest,
    );
    if (cleared) {
      return { record: null, legacyInvalidated: true };
    }
    if (revalidateDepth >= MAX_LEGACY_CIPHERTEXT_REVALIDATE) {
      return { record: null, legacyInvalidated: false };
    }
    const current = await findAmbiguousWriteColumnsBySessionId(sessionId);
    if (!current?.ambiguousWriteCiphertext) {
      return { record: null, legacyInvalidated: false };
    }
    if (current.ambiguousWriteCiphertext.equals(ciphertext)) {
      return { record: null, legacyInvalidated: false };
    }
    return loadRecordFromRow(
      sessionId,
      {
        ciphertext: current.ambiguousWriteCiphertext,
        slotKey: current.ambiguousWriteSlotKey,
        requestDigest: current.ambiguousWriteRequestDigest,
      },
      revalidateDepth + 1,
    );
  }
  return { record: null, legacyInvalidated: false };
}

function ambiguousWriteColumnsEmpty(row: BffSessionRow): boolean {
  return !row.ambiguousWriteSlotKey && !row.ambiguousWriteRequestDigest && !row.ambiguousWriteCiphertext;
}

/** V16 slot reserved without a session-bound snapshot (no known frozen request). */
export async function sessionRowHasUnresolvedLegacySlotOnly(row: BffSessionRow): Promise<boolean> {
  const slotKey = row.ambiguousWriteSlotKey?.trim();
  if (!slotKey || row.ambiguousWriteRequestDigest) {
    return false;
  }
  if (!row.ambiguousWriteCiphertext) {
    return true;
  }
  const loaded = await loadRecordFromRow(row.id, observedAmbiguousColumns(row));
  if (loaded.legacyInvalidated) {
    return true;
  }
  return loaded.record == null;
}

async function tryBackfillDigestFromSnapshot(
  row: BffSessionRow,
  record: AmbiguousWriteRecoveryRecord,
): Promise<boolean> {
  const slotKey = row.ambiguousWriteSlotKey?.trim();
  if (!slotKey || row.ambiguousWriteRequestDigest) {
    return true;
  }
  if (record.frozen.idempotencyKey.trim() !== slotKey) {
    return false;
  }
  const digest = financialWriteRequestDigest(record);
  return casBackfillAmbiguousWriteRequestDigest(row.id, slotKey, digest);
}

export async function getBlockingAmbiguousWriteKey(sessionToken: string): Promise<string | null> {
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return null;
  }
  if (row.ambiguousWriteSlotKey) {
    return row.ambiguousWriteSlotKey;
  }
  if (!row.ambiguousWriteCiphertext) {
    return null;
  }
  const { record } = await loadRecordFromRow(row.id, observedAmbiguousColumns(row));
  return record?.frozen.idempotencyKey ?? null;
}

export async function loadAmbiguousWriteForSession(
  sessionToken: string,
): Promise<AmbiguousWriteRecoveryRecord | null> {
  const { view, row } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !row?.ambiguousWriteCiphertext) {
    return null;
  }
  const { record } = await loadRecordFromRow(row.id, observedAmbiguousColumns(row));
  return record;
}

export async function loadAmbiguousWriteWithMeta(sessionToken: string): Promise<AmbiguousWriteRecoveryLoadResult> {
  const { view, row } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !row) {
    return { record: null, legacyRecoveryInvalidated: false };
  }
  if (ambiguousWriteColumnsEmpty(row)) {
    return { record: null, legacyRecoveryInvalidated: false };
  }

  const slotKey = row.ambiguousWriteSlotKey?.trim() ?? null;
  let record: AmbiguousWriteRecoveryRecord | null = null;
  let legacyRecoveryInvalidated = false;

  if (row.ambiguousWriteCiphertext) {
    const loaded = await loadRecordFromRow(row.id, observedAmbiguousColumns(row));
    record = loaded.record;
    legacyRecoveryInvalidated = loaded.legacyInvalidated;
    if (record && slotKey && record.frozen.idempotencyKey.trim() !== slotKey) {
      return {
        record: null,
        legacyRecoveryInvalidated: false,
        slotSnapshotKeyMismatch: true,
        unresolvedLegacySlot: { idempotencyKey: slotKey },
      };
    }
    if (record && slotKey && !row.ambiguousWriteRequestDigest) {
      const backfilled = await tryBackfillDigestFromSnapshot(row, record);
      if (!backfilled) {
        return {
          record: null,
          legacyRecoveryInvalidated: false,
          slotSnapshotKeyMismatch: true,
          unresolvedLegacySlot: { idempotencyKey: slotKey },
        };
      }
    }
  }

  if (!record && slotKey && !legacyRecoveryInvalidated) {
    return {
      record: null,
      legacyRecoveryInvalidated: false,
      unresolvedLegacySlot: { idempotencyKey: slotKey },
    };
  }

  return { record, legacyRecoveryInvalidated };
}

export async function saveAmbiguousWriteForSession(
  sessionToken: string,
  sessionId: string,
  record: AmbiguousWriteRecoveryRecord,
): Promise<boolean> {
  const { view, row } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !row || row.id !== sessionId) {
    return false;
  }
  const digest = financialWriteRequestDigest(record);
  const ciphertext = encryptAmbiguousRecoveryCiphertext(record, sessionId);
  return casUpdateAmbiguousWriteCiphertext(sessionId, record.frozen.idempotencyKey, digest, ciphertext);
}

export async function clearAmbiguousWriteForSession(
  sessionToken: string,
  idempotencyKey?: string,
): Promise<boolean> {
  try {
    const { view, row } = await resolveSessionView(sessionToken, false);
    if (!view.authenticated || !row) {
      return false;
    }
    if (ambiguousWriteColumnsEmpty(row)) {
      return true;
    }

    const slotKey = row.ambiguousWriteSlotKey?.trim() ?? null;
    const storedDigest = row.ambiguousWriteRequestDigest?.trim() ?? null;
    const existing = row.ambiguousWriteCiphertext
      ? (await loadRecordFromRow(row.id, observedAmbiguousColumns(row))).record
      : null;

    const key = (idempotencyKey ?? existing?.frozen.idempotencyKey ?? slotKey)?.trim();
    if (!key) {
      return false;
    }
    if (slotKey && key !== slotKey) {
      return false;
    }
    if (existing && existing.frozen.idempotencyKey.trim() !== key) {
      return false;
    }

    let cleared = false;
    if (storedDigest) {
      const digest = existing ? financialWriteRequestDigest(existing) : storedDigest;
      if (digest !== storedDigest) {
        return false;
      }
      cleared = await casClearAmbiguousWriteState(row.id, key, digest);
    } else if (slotKey) {
      cleared = await casClearAmbiguousWriteLegacyV16Slot(row.id, slotKey);
    } else {
      return false;
    }
    if (!cleared) {
      return false;
    }
    return isAmbiguousWriteStateEmpty(row.id);
  } catch {
    return false;
  }
}

export async function clearAmbiguousWriteCiphertextForSessionId(sessionId: string): Promise<void> {
  await updateAmbiguousWriteCiphertext(sessionId, null);
}

export async function requireSessionForAmbiguousRead(): Promise<
  { sessionToken: string; sessionId: string } | NextResponse
> {
  const sessionToken = await getSessionTokenOrNull();
  if (!sessionToken) {
    return unauthorized();
  }
  const { view, row } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !row) {
    return unauthorized();
  }
  return { sessionToken, sessionId: row.id };
}

export function reserveConflictResponse(code: "unresolved_write_attempt" | "request_mismatch" = "unresolved_write_attempt"): NextResponse {
  return NextResponse.json(
    {
      error:
        code === "request_mismatch"
          ? "This idempotency key is bound to a different request body for this session."
          : "An uncertain financial write is still open for this session.",
      code,
    },
    { status: 409, headers: NO_STORE_HEADERS },
  );
}

export function snapshotPersistFailedResponse(): NextResponse {
  return NextResponse.json(
    { error: "Could not reserve recovery snapshot", code: "recovery_persist_failed" },
    { status: 503, headers: NO_STORE_HEADERS },
  );
}

export function recoveryClearFailedResponse(): NextResponse {
  return NextResponse.json(
    { error: "Could not clear recovery snapshot", code: "recovery_clear_failed" },
    { status: 503, headers: NO_STORE_HEADERS },
  );
}

export function unresolvedLegacyWriteResponse(): NextResponse {
  return NextResponse.json(
    {
      error:
        "An uncertain write is reserved for this session but the original request is unknown. Check commit status and abandon before submitting.",
      code: "unresolved_legacy_write",
    },
    { status: 409, headers: NO_STORE_HEADERS },
  );
}

export async function reservePreWriteRecoverySnapshot(
  sessionToken: string,
  record: AmbiguousWriteRecoveryRecord,
): Promise<NextResponse | { sessionId: string; requestDigest: string }> {
  try {
    const { view, row } = await resolveSessionView(sessionToken, false);
    if (!view.authenticated || !row) {
      return unauthorized();
    }
    const digest = financialWriteRequestDigest(record);
    const idemKey = record.frozen.idempotencyKey.trim();
    if (await sessionRowHasUnresolvedLegacySlotOnly(row)) {
      if (row.ambiguousWriteSlotKey?.trim() === idemKey) {
        return unresolvedLegacyWriteResponse();
      }
    }
    if (
      row.ambiguousWriteSlotKey?.trim() === idemKey &&
      !row.ambiguousWriteRequestDigest &&
      row.ambiguousWriteCiphertext
    ) {
      const prior = await loadRecordFromRow(row.id, observedAmbiguousColumns(row));
      if (prior.record) {
        const priorDigest = financialWriteRequestDigest(prior.record);
        if (priorDigest !== digest) {
          return reserveConflictResponse("request_mismatch");
        }
        if (prior.record.frozen.idempotencyKey.trim() !== idemKey) {
          return reserveConflictResponse("unresolved_write_attempt");
        }
      }
    }
    const ciphertext = encryptAmbiguousRecoveryCiphertext(record, row.id);
    const result = await reserveAndPersistAmbiguousWrite(
      row.id,
      idemKey,
      digest,
      ciphertext,
    );
    if (result.outcome === "conflicted_key") {
      return reserveConflictResponse("unresolved_write_attempt");
    }
    if (result.outcome === "conflicted_body") {
      return reserveConflictResponse("request_mismatch");
    }
    if (result.outcome === "session_missing") {
      return unauthorized();
    }
    if (result.outcome === "unresolved_legacy_slot") {
      return unresolvedLegacyWriteResponse();
    }
    return { sessionId: row.id, requestDigest: digest };
  } catch {
    return snapshotPersistFailedResponse();
  }
}

export async function releaseAmbiguousWriteAfterDefinitiveFailure(
  sessionToken: string,
  idempotencyKey: string,
  requestDigest: string,
): Promise<boolean> {
  try {
    const row = await findBffSessionByTokenHash(sha256(sessionToken));
    if (!row) {
      return false;
    }
    const key = idempotencyKey.trim();
    if (!row.ambiguousWriteRequestDigest) {
      if (row.ambiguousWriteSlotKey?.trim() !== key) {
        return false;
      }
      const cleared = await casClearAmbiguousWriteLegacyV16Slot(row.id, key);
      return cleared && (await isAmbiguousWriteStateEmpty(row.id));
    }
    const cleared = await casClearAmbiguousWriteState(row.id, key, requestDigest);
    return cleared && (await isAmbiguousWriteStateEmpty(row.id));
  } catch {
    return false;
  }
}

/**
 * Definitive pre-commit rejection — Spring did not commit (per BFF contract).
 * Retain snapshot for 401, 5xx, network/parse failures, and successful upstream bodies
 * until the browser DELETE-acknowledges receipt.
 */
export function isDefinitivePreCommitWriteFailure(response: Response): boolean {
  return response.status === 400 || response.status === 403 || response.status === 409;
}