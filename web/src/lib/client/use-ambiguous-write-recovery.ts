"use client";

import { useCallback, useEffect, useRef } from "react";
import type { ScopeSelection } from "@/lib/access-context-shared";
import type { AmbiguousWriteKind } from "@/lib/ambiguous-write-recovery-types";
import { recoveryScopeMatchesActive } from "@/lib/recovery-scope";
import {
  clearAmbiguousWriteRecovery,
  fetchAmbiguousWriteRecovery,
  fetchIdempotencyWriteStatus,
  LEGACY_RECOVERY_UNAVAILABLE_MESSAGE,
  persistAmbiguousWriteRecovery,
} from "./ambiguous-write-recovery-client";
import { WriteAttemptController, type WriteAttemptUi } from "./write-attempt-controller";

export const ABANDON_UNCERTAIN_ACK_MESSAGE =
  "I understand the previous submission may already exist on the ledger.";

export const RECOVERY_PERSIST_FAILED_MESSAGE =
  "Could not save the uncertain-write recovery snapshot. Stay on this screen and retry submission or persistence before starting a new write.";

export const RECOVERY_CLEAR_FAILED_MESSAGE =
  "Could not clear the server recovery snapshot. Do not start a new write until clearing succeeds or you contact support.";

export const RECOVERY_SCOPE_MISMATCH_MESSAGE =
  "An uncertain write is recorded for a different scope (organization or business filter). Switch back to that scope before retrying or abandoning.";

export const LEGACY_SLOT_UNKNOWN_STATUS_MESSAGE =
  "No committed entry found for this idempotency key. Check ledger history, then explicitly abandon if the write did not post.";

export type AmbiguousRecoveryUi = Partial<WriteAttemptUi> & {
  statusMessage?: string | null;
  recoveredKind?: AmbiguousWriteKind;
  recoveredScope?: ScopeSelection;
  scopeMismatch?: boolean;
  persistFailed?: boolean;
  clearFailed?: boolean;
  legacySlotReconciliation?: boolean;
};

type Options = {
  kind: AmbiguousWriteKind;
  scope: ScopeSelection;
  controllerRef: React.MutableRefObject<WriteAttemptController>;
  onRecoveryState: (ui: AmbiguousRecoveryUi) => void;
};

export function useAmbiguousWriteRecovery({ kind, scope, controllerRef, onRecoveryState }: Options) {
  const restoring = useRef(false);

  const loadServerRecovery = useCallback(async () => {
    if (restoring.current) {
      return;
    }
    restoring.current = true;
    try {
      const loaded = await fetchAmbiguousWriteRecovery(scope);
      if (loaded.legacyRecoveryInvalidated || loaded.slotSnapshotKeyMismatch) {
        onRecoveryState({
          error: loaded.message ?? LEGACY_RECOVERY_UNAVAILABLE_MESSAGE,
          ambiguousUncertain: true,
          offerRetry: false,
          requireAbandonAck: true,
        });
        return;
      }
      if (loaded.unresolvedLegacySlot && !loaded.record) {
        const key = loaded.unresolvedLegacySlot.idempotencyKey;
        controllerRef.current.holdIdempotencyKeyForReconciliation(key);
        onRecoveryState({
          error: loaded.message ?? `An uncertain write is reserved (idempotency key ${key}). Check commit status before retrying or abandoning.`,
          ambiguousUncertain: true,
          offerRetry: false,
          requireAbandonAck: true,
          legacySlotReconciliation: true,
        });
        return;
      }
      const record = loaded.record;
      if (!record) {
        return;
      }
      controllerRef.current.restoreFromRecord(record);
      const scopeMismatch = !recoveryScopeMatchesActive(record.scope, scope);
      onRecoveryState({
        error: record.formTaintedAfterAmbiguous
          ? "The prior submission may already have posted. Check ledger history or abandon before starting a new write."
          : scopeMismatch
            ? RECOVERY_SCOPE_MISMATCH_MESSAGE
            : "An uncertain write from your session was restored. Retry uses the same idempotency key and body, or check whether it committed.",
        offerRetry: !record.formTaintedAfterAmbiguous && !scopeMismatch,
        requireAbandonAck: record.formTaintedAfterAmbiguous,
        ambiguousUncertain: true,
        recoveredKind: record.kind,
        recoveredScope: record.scope,
        scopeMismatch,
      });
    } finally {
      restoring.current = false;
    }
  }, [controllerRef, onRecoveryState, scope]);

  useEffect(() => {
    void loadServerRecovery();
  }, [loadServerRecovery]);

  const persistAfterAmbiguous = useCallback(async (): Promise<boolean> => {
    const record = controllerRef.current.exportRecoveryRecord(kind, scope);
    if (!record) {
      return true;
    }
    const ok = await persistAmbiguousWriteRecovery(scope, record);
    if (!ok) {
      onRecoveryState({ persistFailed: true, error: RECOVERY_PERSIST_FAILED_MESSAGE, ambiguousUncertain: true });
    }
    return ok;
  }, [controllerRef, kind, onRecoveryState, scope]);

  const clearServerRecovery = useCallback(async (options?: { abandon?: boolean; idempotencyKey?: string }): Promise<boolean> => {
    const record = controllerRef.current.exportRecoveryRecord(kind, scope);
    const idempotencyKey =
      options?.idempotencyKey ?? record?.frozen.idempotencyKey ?? controllerRef.current.idempotencyKey;
    const ok = await clearAmbiguousWriteRecovery(scope, idempotencyKey, options);
    if (!ok) {
      onRecoveryState({ clearFailed: true, error: RECOVERY_CLEAR_FAILED_MESSAGE, ambiguousUncertain: true });
    }
    return ok;
  }, [controllerRef, kind, onRecoveryState, scope]);

  const checkCommitted = useCallback(async () => {
    const record = controllerRef.current.exportRecoveryRecord(kind, scope);
    const key = record?.frozen.idempotencyKey ?? controllerRef.current.idempotencyKey;
    const checkScope = record?.scope ?? scope;
    const status = await fetchIdempotencyWriteStatus(checkScope, key);
    if (!status) {
      onRecoveryState({ statusMessage: "Could not check commit status." });
      return;
    }
    if (status.status === "committed" && status.entryId && status.ledgerId) {
      onRecoveryState({
        statusMessage: `This idempotency key already committed entry ${status.entryId}. Open ledger history to confirm.`,
      });
      return;
    }
    if (status.status === "submitted") {
      onRecoveryState({
        statusMessage:
          "This entry was received and is waiting for approval. It is not in the ledger yet; see the ledger's waiting entries. Do not post it again.",
      });
      return;
    }
    const legacyOnly = controllerRef.current.isLegacySlotReconciliationOnly;
    onRecoveryState({
      statusMessage: legacyOnly
        ? LEGACY_SLOT_UNKNOWN_STATUS_MESSAGE
        : "No committed entry found for this idempotency key yet. You may still retry the exact frozen request.",
      offerRetry: legacyOnly ? false : undefined,
    });
  }, [controllerRef, kind, onRecoveryState, scope]);

  return { persistAfterAmbiguous, clearServerRecovery, checkCommitted, reloadRecovery: loadServerRecovery };
}

export function ledgerHistoryHref(kind: AmbiguousWriteKind, ledgerId: string | null, organizationScope: boolean): string {
  if (kind === "reversal" && ledgerId) {
    return `/ledgers/${ledgerId}`;
  }
  return organizationScope ? "/ledgers" : "/ledgers";
}