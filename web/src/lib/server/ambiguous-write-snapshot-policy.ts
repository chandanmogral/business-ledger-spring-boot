import "server-only";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";
import { scopeSelectionKey } from "@/lib/recovery-scope";

export function snapshotFrozenPayloadIdentical(
  a: AmbiguousWriteRecoveryRecord,
  b: AmbiguousWriteRecoveryRecord,
): boolean {
  return (
    a.frozen.idempotencyKey === b.frozen.idempotencyKey &&
    a.frozen.path === b.frozen.path &&
    a.frozen.serializedBody === b.frozen.serializedBody &&
    a.kind === b.kind &&
    scopeSelectionKey(a.scope) === scopeSelectionKey(b.scope)
  );
}

/**
 * Allow PUT only when the frozen attempt is unchanged, or formTaintedAfterAmbiguous
 * moves false → true with no other field changes.
 */
export function allowedAmbiguousSnapshotPut(
  existing: AmbiguousWriteRecoveryRecord,
  incoming: AmbiguousWriteRecoveryRecord,
): boolean {
  if (snapshotFrozenPayloadIdentical(existing, incoming)) {
    if (existing.formTaintedAfterAmbiguous === incoming.formTaintedAfterAmbiguous) {
      return true;
    }
    return !existing.formTaintedAfterAmbiguous && incoming.formTaintedAfterAmbiguous;
  }
  return false;
}