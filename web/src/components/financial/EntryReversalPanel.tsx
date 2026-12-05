"use client";

import Link from "next/link";
import { useRef, useState } from "react";
import type { LedgerEntryDetail } from "@/lib/financial/types";
import type { ScopeSelection } from "@/lib/access-context-shared";
import { financialWriteJson } from "@/lib/client/financial-write";
import { WriteAttemptController } from "@/lib/client/write-attempt-controller";
import { blocksFinancialWriteNavigation } from "@/lib/client/financial-write-flow-guards";
import { ABANDON_UNCERTAIN_ACK_MESSAGE, useAmbiguousWriteRecovery } from "@/lib/client/use-ambiguous-write-recovery";
import { reduceWriteSubmitResult } from "@/lib/client/write-submit-flow";
import { canReverse } from "@/lib/financial/write-capabilities";
import styles from "./FinancialLayout.module.css";

type Props = {
  ledgerId: string;
  entry: LedgerEntryDetail;
  ledgerCapabilities: string[];
  scope: ScopeSelection;
};

export function EntryReversalPanel({ ledgerId, entry, ledgerCapabilities, scope }: Props) {
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState("");
  const [description, setDescription] = useState(`Reversal of ${entry.description}`);
  const [error, setError] = useState<string | null>(null);
  const [offerRetry, setOfferRetry] = useState(false);
  const [requireAbandonAck, setRequireAbandonAck] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [abandonAck, setAbandonAck] = useState(false);
  const [unresolvedAttempt, setUnresolvedAttempt] = useState(false);
  const [recoveryScopeMismatch, setRecoveryScopeMismatch] = useState(false);
  const [recoveryPersistFailed, setRecoveryPersistFailed] = useState(false);
  const [legacySlotReconciliation, setLegacySlotReconciliation] = useState(false);
  const [successId, setSuccessId] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const writeAttempt = useRef(new WriteAttemptController());

  const blockedReason =
    entry.transferId != null
      ? "Transfer legs cannot be reversed individually."
      : entry.reversedByEntryId != null
        ? "This entry was already reversed."
        : entry.reversesEntryId != null
          ? "Reversal entries cannot be reversed again."
          : null;

  const { persistAfterAmbiguous, clearServerRecovery, checkCommitted } = useAmbiguousWriteRecovery({
    kind: "reversal",
    scope,
    controllerRef: writeAttempt,
    onRecoveryState: (ui) => {
      if (ui.error !== undefined) {
        setError(ui.error);
      }
      if (ui.offerRetry !== undefined) {
        setOfferRetry(ui.offerRetry);
      }
      if (ui.requireAbandonAck !== undefined) {
        setRequireAbandonAck(ui.requireAbandonAck);
      }
      if (ui.statusMessage !== undefined) {
        setStatusMessage(ui.statusMessage);
      }
      if (ui.ambiguousUncertain) {
        setUnresolvedAttempt(true);
      }
      if (ui.scopeMismatch !== undefined) {
        setRecoveryScopeMismatch(ui.scopeMismatch);
      }
      if (ui.persistFailed) {
        setRecoveryPersistFailed(true);
      }
      if (ui.legacySlotReconciliation !== undefined) {
        setLegacySlotReconciliation(ui.legacySlotReconciliation);
      }
    },
  });

  if (!canReverse(ledgerCapabilities) || blockedReason) {
    return null;
  }

  function onFieldEdit(mutator: () => void): void {
    mutator();
    const editUi = writeAttempt.current.onFormEdit();
    if (editUi.error) {
      setError(editUi.error);
      setOfferRetry(false);
      setRequireAbandonAck(editUi.requireAbandonAck);
      void persistAfterAmbiguous().then((ok) => setRecoveryPersistFailed(!ok));
    } else {
      writeAttempt.current.rotateKeyForNewDraft();
    }
  }

  async function abandonUncertainAttempt(): Promise<void> {
    if (!abandonAck) {
      setError(ABANDON_UNCERTAIN_ACK_MESSAGE);
      return;
    }
    const cleared = await clearServerRecovery({ abandon: true });
    if (!cleared) {
      return;
    }
    const ui = writeAttempt.current.abandonUncertainAttempt();
    setAbandonAck(false);
    setError(null);
    setStatusMessage(null);
    setOfferRetry(ui.offerRetry);
    setRequireAbandonAck(ui.requireAbandonAck);
    setUnresolvedAttempt(false);
    setRecoveryScopeMismatch(false);
    setRecoveryPersistFailed(false);
    setLegacySlotReconciliation(false);
  }

  async function submit() {
    if (
      pending ||
      blocksFinancialWriteNavigation({ legacySlotReconciliation, recoveryScopeMismatch, recoveryPersistFailed })
    ) {
      return;
    }
    if (!reason.trim() || !description.trim()) {
      setError("Reason and description are required.");
      return;
    }
    const path = `/api/bff/financial/ledgers/${ledgerId}/entries/${entry.id}/reverse`;
    const liveBody = {
      description: description.trim(),
      reference: entry.reference,
      reason: reason.trim(),
    };
    const prepared = writeAttempt.current.prepareSubmit(path, liveBody);
    if (!prepared.ok) {
      setError(prepared.message);
      return;
    }
    const body = JSON.parse(prepared.payload.serializedBody) as typeof liveBody;

    setPending(true);
    setError(null);
    setOfferRetry(false);
    try {
      const result = await financialWriteJson<{ id: string }>(
        prepared.payload.path,
        scope,
        body,
        prepared.payload.idempotencyKey,
      );
      if (!result.ok) {
        const ui = reduceWriteSubmitResult(result);
        const attemptUi = writeAttempt.current.applyResult(result);
        setError(ui.error);
        setOfferRetry(writeAttempt.current.canOfferRetry(ui.offerRetry));
        setRequireAbandonAck(attemptUi.requireAbandonAck);
        setUnresolvedAttempt(true);
        const persisted = await persistAfterAmbiguous();
        setRecoveryPersistFailed(!persisted);
        return;
      }
      const committedKey = prepared.payload.idempotencyKey;
      writeAttempt.current.applyResult(result);
      setUnresolvedAttempt(false);
      const cleared = await clearServerRecovery({ idempotencyKey: committedKey });
      if (!cleared) {
        setSuccessId(result.data.id);
        setError("Reversal posted but recovery snapshot could not be cleared. Retry clearing before another write.");
        setUnresolvedAttempt(true);
        return;
      }
      setRecoveryPersistFailed(false);
      setRecoveryScopeMismatch(false);
      setSuccessId(result.data.id);
      setRequireAbandonAck(false);
    } finally {
      setPending(false);
    }
  }

  if (successId) {
    return (
      <div className={styles.card} role="status">
        <p>Reversal posted.</p>
        <Link className={styles.linkButton} href={`/ledgers/${ledgerId}/entries/${successId}`}>
          View reversal entry
        </Link>
      </div>
    );
  }

  return (
    <section className={styles.card} aria-labelledby="reverse-heading">
      <h2 id="reverse-heading" className={styles.heading}>
        Reverse entry
      </h2>
      <p className={styles.subheading}>
        Creates a linked reversal entry. The original entry remains in the ledger history.
      </p>
      {!open ? (
        <button type="button" className={styles.secondaryButton} onClick={() => setOpen(true)}>
          Reverse this entry
        </button>
      ) : (
        <form
          className={styles.toolbar}
          onSubmit={(event) => {
            event.preventDefault();
            void submit();
          }}
        >
          <div className={styles.field}>
            <label htmlFor="reverse-description">Description</label>
            <input
              id="reverse-description"
              value={description}
              onChange={(event) => onFieldEdit(() => setDescription(event.target.value))}
            />
          </div>
          <div className={styles.field}>
            <label htmlFor="reverse-reason">Reason</label>
            <input
              id="reverse-reason"
              value={reason}
              onChange={(event) => onFieldEdit(() => setReason(event.target.value))}
              required
            />
          </div>
          {statusMessage && (
            <div className={styles.card} role="status">
              <p>{statusMessage}</p>
            </div>
          )}
          {error && (
            <div className={styles.errorBox} role="alert">
              <p>{error}</p>
              {(requireAbandonAck || unresolvedAttempt) && (
                <div className={styles.actions}>
                  <Link
                    className={styles.linkButton}
                    href={`/ledgers/${ledgerId}`}
                    target="_blank"
                    rel="noopener noreferrer"
                  >
                    Check ledger history (new tab)
                  </Link>
                  <button type="button" className={styles.secondaryButton} disabled={pending} onClick={() => void checkCommitted()}>
                    Check if committed
                  </button>
                </div>
              )}
              {requireAbandonAck && (
                <>
                  <label className={styles.field}>
                    <input type="checkbox" checked={abandonAck} onChange={(event) => setAbandonAck(event.target.checked)} />
                    {ABANDON_UNCERTAIN_ACK_MESSAGE}
                  </label>
                  <button type="button" className={styles.secondaryButton} onClick={() => void abandonUncertainAttempt()}>
                    Abandon uncertain attempt
                  </button>
                </>
              )}
              {offerRetry && !requireAbandonAck && (
                <button type="button" className={styles.secondaryButton} disabled={pending} onClick={() => void submit()}>
                  Retry with same key
                </button>
              )}
            </div>
          )}
          <div className={styles.actions}>
            <button type="button" className={styles.secondaryButton} onClick={() => setOpen(false)}>
              Cancel
            </button>
            <button
              type="submit"
              className={styles.primaryButton}
              disabled={pending || requireAbandonAck || legacySlotReconciliation}
            >
              {pending ? "Submitting…" : "Confirm reversal"}
            </button>
          </div>
        </form>
      )}
    </section>
  );
}