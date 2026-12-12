/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchLedgerList } from "@/lib/client/financial-fetch";
import { financialWriteJson } from "@/lib/client/financial-write";
import { WriteAttemptController } from "@/lib/client/write-attempt-controller";
import { blocksFinancialWriteNavigation } from "@/lib/client/financial-write-flow-guards";
import {
  ABANDON_UNCERTAIN_ACK_MESSAGE,
  ledgerHistoryHref,
  useAmbiguousWriteRecovery,
} from "@/lib/client/use-ambiguous-write-recovery";
import { reduceWriteSubmitResult } from "@/lib/client/write-submit-flow";
import { EntryEventIcon } from "@/components/shell/icons";
import type { LedgerSummary } from "@/lib/financial/types";
import { eventActivityLabel, eventEffectSentence, eventTypesForDirection } from "@/lib/financial/event-types";
import { ledgerOptionLabel } from "@/lib/financial/ledger-purpose";
import { rupeesToPaise } from "@/lib/financial/rupees-to-paise";
import { canPostLedgerEntry, canTransfer } from "@/lib/financial/write-capabilities";
import { CURRENCY_MARK, formatInrFromPaise } from "@/lib/money";
import { EmptyState } from "@/components/ui/EmptyState";
import { isPendingApprovalResult, progressSummary } from "@/lib/approvals/types";
import styles from "./FinancialLayout.module.css";

type Mode = "event" | "transfer";

export function NewEntryWorkspace() {
  const router = useRouter();
  const { organizationId, businessIds, scopeStatus, capabilities } = useShellScope();
  const scope = useMemo(() => ({ organizationId, businessIds }), [organizationId, businessIds]);
  const writeAttempt = useRef(new WriteAttemptController());
  const [ledgers, setLedgers] = useState<LedgerSummary[]>([]);
  const [mode, setMode] = useState<Mode>("event");
  const [step, setStep] = useState<"form" | "review" | "success">("form");
  const [error, setError] = useState<string | null>(null);
  const [offerRetry, setOfferRetry] = useState(false);
  const [requireAbandonAck, setRequireAbandonAck] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [abandonAck, setAbandonAck] = useState(false);
  const [unresolvedAttempt, setUnresolvedAttempt] = useState(false);
  const [recoveryScopeMismatch, setRecoveryScopeMismatch] = useState(false);
  const [recoveryPersistFailed, setRecoveryPersistFailed] = useState(false);
  const [legacySlotReconciliation, setLegacySlotReconciliation] = useState(false);
  const [pending, setPending] = useState(false);
  const [successHref, setSuccessHref] = useState<string | null>(null);
  // Set when the entry was held for approval instead of posted (ADR-0004).
  const [heldForApproval, setHeldForApproval] = useState<{ ledgerId: string; rule: string } | null>(null);
  const [transferSuccess, setTransferSuccess] = useState<{ outboundId: string; inboundId: string; sourceId: string; destId: string } | null>(null);
  const [form, setForm] = useState({
    ledgerId: "",
    sourceLedgerId: "",
    destinationLedgerId: "",
    eventType: "",
    amountRupee: "",
    entryDate: "",
    description: "",
    reference: "",
  });

  const allowPost = canPostLedgerEntry(capabilities);
  const allowTransfer = canTransfer(capabilities);

  const { persistAfterAmbiguous, clearServerRecovery, checkCommitted } = useAmbiguousWriteRecovery({
    kind: mode,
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
      if (ui.recoveredKind === "event" || ui.recoveredKind === "transfer") {
        setMode(ui.recoveredKind);
      }
    },
  });

  useEffect(() => {
    if (scopeStatus !== "ok" || !organizationId || !allowPost) {
      setLedgers([]);
      return;
    }
    void fetchLedgerList<LedgerSummary[]>(scope).then((result) => {
      if (result.ok) {
        setLedgers(result.data);
      }
    });
  }, [scope, scopeStatus, organizationId, allowPost]);

  const postableLedgers = ledgers.filter((ledger) => canPostLedgerEntry(ledger.capabilities));
  const transferLedgers = ledgers.filter((ledger) => canTransfer(ledger.capabilities));

  const selectedLedger = postableLedgers.find((ledger) => ledger.id === form.ledgerId) ?? null;
  const events = selectedLedger?.direction ? eventTypesForDirection(selectedLedger.direction) : [];

  function applyFormEdit(mutator: (prev: typeof form) => typeof form): void {
    const editUi = writeAttempt.current.onFormEdit();
    setForm(mutator);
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

  function goReview(event: FormEvent) {
    event.preventDefault();
    if (blocksFinancialWriteNavigation({ legacySlotReconciliation, recoveryScopeMismatch, recoveryPersistFailed })) {
      return;
    }
    setError(null);
    const paise = rupeesToPaise(form.amountRupee);
    if (!paise.ok) {
      setError(paise.error);
      return;
    }
    if (!form.entryDate || !form.description.trim()) {
      setError("Date and description are required.");
      return;
    }
    if (mode === "event") {
      if (!form.ledgerId || !form.eventType) {
        setError("Choose a ledger and event type.");
        return;
      }
    } else if (!form.sourceLedgerId || !form.destinationLedgerId || form.sourceLedgerId === form.destinationLedgerId) {
      setError("Choose distinct source and destination ledgers.");
      return;
    }
    setStep("review");
  }

  async function submitConfirmed() {
    if (
      pending ||
      blocksFinancialWriteNavigation({ legacySlotReconciliation, recoveryScopeMismatch, recoveryPersistFailed })
    ) {
      return;
    }
    const paise = rupeesToPaise(form.amountRupee);
    if (!paise.ok) {
      setError(paise.error);
      return;
    }
    const path =
      mode === "event"
        ? `/api/bff/financial/ledgers/${form.ledgerId}/events`
        : "/api/bff/financial/transfers";
    const liveBody =
      mode === "event"
        ? {
            eventType: form.eventType,
            amountPaise: paise.paise,
            entryDate: form.entryDate,
            description: form.description.trim(),
            reference: form.reference.trim() || null,
          }
        : {
            sourceLedgerId: form.sourceLedgerId,
            destinationLedgerId: form.destinationLedgerId,
            amountPaise: paise.paise,
            entryDate: form.entryDate,
            description: form.description.trim(),
            reference: form.reference.trim() || null,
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
    type TransferPayload = { outbound: { id: string }; inbound: { id: string }; sourceLedgerId: string; destinationLedgerId: string };
    try {
      const result = await financialWriteJson<{ id: string } | TransferPayload>(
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
        setError("Entry posted but recovery snapshot could not be cleared. Retry clearing before another write.");
        setUnresolvedAttempt(true);
        return;
      }
      setRecoveryPersistFailed(false);
      setRecoveryScopeMismatch(false);
      if (mode === "event" && isPendingApprovalResult(result.data)) {
        const held = result.data.submission;
        setHeldForApproval({ ledgerId: held.ledgerId, rule: progressSummary(held) });
        setSuccessHref(null);
        setTransferSuccess(null);
      } else if (mode === "event") {
        const entryId = (result.data as { id: string }).id;
        setHeldForApproval(null);
        setSuccessHref(`/ledgers/${form.ledgerId}/entries/${entryId}`);
        setTransferSuccess(null);
      } else {
        const transfer = result.data as TransferPayload;
        setTransferSuccess({
          outboundId: transfer.outbound.id,
          inboundId: transfer.inbound.id,
          sourceId: transfer.sourceLedgerId,
          destId: transfer.destinationLedgerId,
        });
        setSuccessHref(null);
      }
      setStep("success");
      setRequireAbandonAck(false);
    } finally {
      setPending(false);
    }
  }

  if (!allowPost) {
    return <EmptyState title="Read-only access" description="You do not have permission to post entries in this scope." />;
  }

  const previewPaise = rupeesToPaise(form.amountRupee);
  const effectSentence =
    selectedLedger?.direction && form.eventType
      ? eventEffectSentence(form.eventType, selectedLedger.direction)
      : null;
  const sourceLedger = transferLedgers.find((ledger) => ledger.id === form.sourceLedgerId) ?? null;
  const destinationLedger = transferLedgers.find((ledger) => ledger.id === form.destinationLedgerId) ?? null;

  return (
    <div className={styles.page}>
      <div className={styles.entryColumn}>
        <h1 className={styles.heading}>New entry</h1>
        {step === "success" && (
          <div className={styles.entryCard} role="status">
            {heldForApproval ? (
              <>
                <p>
                  <strong>Sent for approval.</strong> The entry is not in the ledger yet. It will be posted, and the balance
                  updated, once it is approved.
                </p>
                {heldForApproval.rule ? <p>Waiting on: {heldForApproval.rule}.</p> : null}
                <Link className={styles.linkButton} href={`/ledgers/${heldForApproval.ledgerId}`}>
                  View ledger and waiting entries
                </Link>
              </>
            ) : (
              <p>{mode === "event" ? "Entry posted successfully." : "Transfer posted successfully."}</p>
            )}
            {successHref && (
              <Link className={styles.linkButton} href={successHref}>
                View entry
              </Link>
            )}
            {transferSuccess && (
              <div className={styles.actions}>
                <Link className={styles.linkButton} href={`/ledgers/${transferSuccess.sourceId}/entries/${transferSuccess.outboundId}`}>
                  View outbound leg
                </Link>
                <Link className={styles.linkButton} href={`/ledgers/${transferSuccess.destId}/entries/${transferSuccess.inboundId}`}>
                  View inbound leg
                </Link>
              </div>
            )}
            <button
              type="button"
              className={styles.secondaryButton}
              onClick={() => {
                setStep("form");
                setSuccessHref(null);
                setTransferSuccess(null);
                setHeldForApproval(null);
                writeAttempt.current.abandonUncertainAttempt();
                void router.refresh();
              }}
            >
              Post another
            </button>
          </div>
        )}
        {step === "form" && (
          <form className={styles.entryCard} onSubmit={goReview}>
            {allowTransfer && (
              <div className={styles.entryMode} role="radiogroup" aria-label="Entry mode">
                <label className={mode === "event" ? styles.entryModeSelected : styles.entryModeOption}>
                  <input
                    type="radio"
                    name="entry-mode"
                    checked={mode === "event"}
                    onChange={() => setMode("event")}
                  />
                  Record activity
                </label>
                <label className={mode === "transfer" ? styles.entryModeSelected : styles.entryModeOption}>
                  <input
                    type="radio"
                    name="entry-mode"
                    checked={mode === "transfer"}
                    onChange={() => setMode("transfer")}
                  />
                  Transfer
                </label>
              </div>
            )}
            {mode === "event" ? (
              <>
                <div className={styles.field}>
                  <label htmlFor="ledgerId">Ledger</label>
                  <select
                    id="ledgerId"
                    value={form.ledgerId}
                    onChange={(event) => applyFormEdit((prev) => ({ ...prev, ledgerId: event.target.value, eventType: "" }))}
                  >
                    <option value="">Select ledger</option>
                    {postableLedgers.map((ledger) => (
                      <option key={ledger.id} value={ledger.id}>
                        {ledgerOptionLabel(ledger.displayName, ledger.direction)}
                      </option>
                    ))}
                  </select>
                </div>
                <fieldset className={styles.eventFieldset}>
                  <legend>What happened?</legend>
                  {events.length > 0 ? (
                    <div className={styles.eventGrid}>
                      {events.map((eventType) => {
                        const selected = form.eventType === eventType;
                        return (
                          <label key={eventType} className={selected ? styles.eventTileSelected : styles.eventTile}>
                            <input
                              type="radio"
                              name="eventType"
                              value={eventType}
                              checked={selected}
                              onChange={() => applyFormEdit((prev) => ({ ...prev, eventType }))}
                            />
                            <EntryEventIcon eventType={eventType} />
                            <span>{eventActivityLabel(eventType)}</span>
                          </label>
                        );
                      })}
                    </div>
                  ) : (
                    <p className={styles.eventEffect}>
                      {selectedLedger
                        ? "This ledger has no recorded purpose, so there is no activity to post."
                        : "Select a ledger to see its activities."}
                    </p>
                  )}
                  {effectSentence ? (
                    <p className={styles.eventEffect} aria-live="polite">
                      {effectSentence}
                    </p>
                  ) : null}
                </fieldset>
              </>
            ) : (
              <>
                <div className={styles.field}>
                  <label htmlFor="sourceLedgerId">Source ledger</label>
                  <select
                    id="sourceLedgerId"
                    value={form.sourceLedgerId}
                    onChange={(event) => applyFormEdit((prev) => ({ ...prev, sourceLedgerId: event.target.value }))}
                  >
                    <option value="">Select source</option>
                    {transferLedgers.map((ledger) => (
                      <option key={ledger.id} value={ledger.id}>
                        {ledgerOptionLabel(ledger.displayName, ledger.direction)}
                      </option>
                    ))}
                  </select>
                </div>
                <div className={styles.field}>
                  <label htmlFor="destinationLedgerId">Destination ledger</label>
                  <select
                    id="destinationLedgerId"
                    value={form.destinationLedgerId}
                    onChange={(event) => applyFormEdit((prev) => ({ ...prev, destinationLedgerId: event.target.value }))}
                  >
                    <option value="">Select destination</option>
                    {transferLedgers
                      .filter((ledger) => ledger.id !== form.sourceLedgerId)
                      .map((ledger) => (
                        <option key={ledger.id} value={ledger.id}>
                          {ledgerOptionLabel(ledger.displayName, ledger.direction)}
                        </option>
                      ))}
                  </select>
                </div>
                <p className={styles.eventEffect}>Moves the amount from the source ledger to the destination ledger.</p>
              </>
            )}
            <div className={styles.entryPair}>
              <div className={styles.field}>
                <label htmlFor="amountRupee">Amount</label>
                <div className={styles.amountField}>
                  <span aria-hidden="true">{CURRENCY_MARK}</span>
                  <input
                    id="amountRupee"
                    inputMode="decimal"
                    value={form.amountRupee}
                    onChange={(event) => applyFormEdit((prev) => ({ ...prev, amountRupee: event.target.value }))}
                  />
                </div>
              </div>
              <div className={styles.field}>
                <label htmlFor="entryDate">Date</label>
                <input
                  id="entryDate"
                  type="date"
                  value={form.entryDate}
                  onChange={(event) => applyFormEdit((prev) => ({ ...prev, entryDate: event.target.value }))}
                />
              </div>
            </div>
            <div className={styles.field}>
              <label htmlFor="description">Description (optional)</label>
              <input
                id="description"
                placeholder="What was this for?"
                value={form.description}
                onChange={(event) => applyFormEdit((prev) => ({ ...prev, description: event.target.value }))}
              />
            </div>
            <details className={styles.entryDetails}>
              <summary>Reference (optional)</summary>
              <div className={styles.field}>
                <label htmlFor="reference">Reference</label>
                <input
                  id="reference"
                  value={form.reference}
                  onChange={(event) => applyFormEdit((prev) => ({ ...prev, reference: event.target.value }))}
                />
              </div>
            </details>
            <div className={styles.entryActions}>
              <button type="submit" className={styles.primaryButton} disabled={requireAbandonAck || legacySlotReconciliation}>
                Review entry
              </button>
            </div>
          </form>
        )}
        {step === "review" && (
          <div className={styles.entryCard}>
            <h2 className={styles.heading}>Review entry</h2>
            <dl className={styles.reviewList}>
              {mode === "event" ? (
                <>
                  <div>
                    <dt>Ledger</dt>
                    <dd>{selectedLedger ? ledgerOptionLabel(selectedLedger.displayName, selectedLedger.direction) : "—"}</dd>
                  </div>
                  <div>
                    <dt>Activity</dt>
                    <dd>{form.eventType ? eventActivityLabel(form.eventType) : "—"}</dd>
                  </div>
                </>
              ) : (
                <>
                  <div>
                    <dt>From</dt>
                    <dd>{sourceLedger ? ledgerOptionLabel(sourceLedger.displayName, sourceLedger.direction) : "—"}</dd>
                  </div>
                  <div>
                    <dt>To</dt>
                    <dd>{destinationLedger ? ledgerOptionLabel(destinationLedger.displayName, destinationLedger.direction) : "—"}</dd>
                  </div>
                </>
              )}
              <div>
                <dt>Amount</dt>
                <dd>{previewPaise.ok ? formatInrFromPaise(previewPaise.paise) : "—"}</dd>
              </div>
              <div>
                <dt>Date</dt>
                <dd>{form.entryDate || "—"}</dd>
              </div>
              {form.description.trim() ? (
                <div>
                  <dt>Description</dt>
                  <dd>{form.description.trim()}</dd>
                </div>
              ) : null}
              {form.reference.trim() ? (
                <div>
                  <dt>Reference</dt>
                  <dd>{form.reference.trim()}</dd>
                </div>
              ) : null}
            </dl>
            {effectSentence ? <p className={styles.eventEffect}>{effectSentence}</p> : null}
            <p className={styles.subheading}>
              After a failed submit, retry reuses the same request until you abandon it or it succeeds.
            </p>
            <div className={styles.entryActions}>
              <button type="button" className={styles.secondaryButton} disabled={pending} onClick={() => setStep("form")}>
                Back
              </button>
              <button
                type="button"
                className={styles.primaryButton}
                disabled={pending || requireAbandonAck || legacySlotReconciliation}
                onClick={() => void submitConfirmed()}
              >
                {pending ? "Submitting…" : "Confirm and post"}
              </button>
            </div>
          </div>
        )}
        {statusMessage && (
          <div className={styles.entryCard} role="status">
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
                  href={ledgerHistoryHref(mode, mode === "event" ? form.ledgerId : form.sourceLedgerId, true)}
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
              <button type="button" className={styles.secondaryButton} disabled={pending} onClick={() => void submitConfirmed()}>
                Retry with same key
              </button>
            )}
          </div>
        )}
      </div>
    </div>
  );
}