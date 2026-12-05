/* eslint-disable react-hooks/set-state-in-effect -- scope-keyed BFF fetches reset UI state */
"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useRef, useState, type FormEvent } from "react";
import { useShellScope } from "@/components/shell/ShellScopeProvider";
import { fetchFinancialJson } from "@/lib/client/financial-fetch";
import { financialWriteJson } from "@/lib/client/financial-write";
import { WriteAttemptController } from "@/lib/client/write-attempt-controller";
import { blocksFinancialWriteNavigation } from "@/lib/client/financial-write-flow-guards";
import {
  ABANDON_UNCERTAIN_ACK_MESSAGE,
  ledgerHistoryHref,
  useAmbiguousWriteRecovery,
} from "@/lib/client/use-ambiguous-write-recovery";
import { reduceWriteSubmitResult } from "@/lib/client/write-submit-flow";
import type { LedgerSummary } from "@/lib/financial/types";
import { eventPreviewLabel, eventTypesForDirection } from "@/lib/financial/event-types";
import { rupeesToPaise } from "@/lib/financial/rupees-to-paise";
import { canPostLedgerEntry, canTransfer } from "@/lib/financial/write-capabilities";
import { formatInrFromPaise } from "@/lib/money";
import { ScopeContextBanner } from "./ScopeContextBanner";
import { EmptyState } from "@/components/ui/EmptyState";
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
    void fetchFinancialJson<LedgerSummary[]>("/api/bff/financial/ledgers", scope).then((result) => {
      if (result.ok) {
        setLedgers(result.data);
      }
    });
  }, [scope, scopeStatus, organizationId, allowPost]);

  const postableLedgers = ledgers.filter((ledger) => canPostLedgerEntry(ledger.capabilities));
  const transferLedgers = ledgers.filter((ledger) => canTransfer(ledger.capabilities));

  const selectedLedger = postableLedgers.find((ledger) => ledger.id === form.ledgerId) ?? null;
  const events =
    selectedLedger != null ? eventTypesForDirection(selectedLedger.direction) : [];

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
      if (mode === "event") {
        const entryId = (result.data as { id: string }).id;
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
  const previewText =
    previewPaise.ok && selectedLedger && form.eventType
      ? eventPreviewLabel(form.eventType, selectedLedger.direction, previewPaise.paise)
      : previewPaise.ok
        ? `Move ${formatInrFromPaise(previewPaise.paise)} between ledgers on ${form.entryDate || "the selected date"}.`
        : "";

  return (
    <div className={styles.page}>
      <header>
        <h1 className={styles.heading}>New entry</h1>
        <p className={styles.subheading}>Post a server-generated ledger event or paired transfer. Journal lines are created by the server.</p>
      </header>
      <ScopeContextBanner />
      {allowTransfer && (
        <div className={styles.actions}>
          <button type="button" className={mode === "event" ? styles.primaryButton : styles.secondaryButton} onClick={() => setMode("event")}>
            Post event
          </button>
          <button type="button" className={mode === "transfer" ? styles.primaryButton : styles.secondaryButton} onClick={() => setMode("transfer")}>
            Transfer
          </button>
        </div>
      )}
      {step === "success" && (
        <div className={styles.card} role="status">
          <p>{mode === "event" ? "Entry posted successfully." : "Transfer posted successfully."}</p>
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
              writeAttempt.current.abandonUncertainAttempt();
              void router.refresh();
            }}
          >
            Post another
          </button>
        </div>
      )}
      {step !== "success" && (
        <form className={styles.toolbar} onSubmit={goReview}>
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
                      {ledger.displayName} ({ledger.direction})
                    </option>
                  ))}
                </select>
              </div>
              <div className={styles.field}>
                <label htmlFor="eventType">Event type</label>
                <select
                  id="eventType"
                  value={form.eventType}
                  onChange={(event) => applyFormEdit((prev) => ({ ...prev, eventType: event.target.value }))}
                  disabled={!form.ledgerId}
                >
                  <option value="">Select event</option>
                  {events.map((eventType) => (
                    <option key={eventType} value={eventType}>
                      {eventType.replaceAll("_", " ")}
                    </option>
                  ))}
                </select>
              </div>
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
                      {ledger.displayName}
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
                        {ledger.displayName}
                      </option>
                    ))}
                </select>
              </div>
            </>
          )}
          <div className={styles.field}>
            <label htmlFor="amountRupee">Amount (INR)</label>
            <input
              id="amountRupee"
              inputMode="decimal"
              value={form.amountRupee}
              onChange={(event) => applyFormEdit((prev) => ({ ...prev, amountRupee: event.target.value }))}
            />
          </div>
          <div className={styles.field}>
            <label htmlFor="entryDate">Entry date</label>
            <input
              id="entryDate"
              type="date"
              value={form.entryDate}
              onChange={(event) => applyFormEdit((prev) => ({ ...prev, entryDate: event.target.value }))}
            />
          </div>
          <div className={styles.field}>
            <label htmlFor="description">Description</label>
            <input
              id="description"
              value={form.description}
              onChange={(event) => applyFormEdit((prev) => ({ ...prev, description: event.target.value }))}
            />
          </div>
          <div className={styles.field}>
            <label htmlFor="reference">Reference (optional)</label>
            <input
              id="reference"
              value={form.reference}
              onChange={(event) => applyFormEdit((prev) => ({ ...prev, reference: event.target.value }))}
            />
          </div>
          {step === "form" && (
            <button type="submit" className={styles.primaryButton} disabled={requireAbandonAck || legacySlotReconciliation}>
              Review
            </button>
          )}
        </form>
      )}
      {step === "review" && (
        <div className={styles.card}>
          <p>{previewText}</p>
          <p className={styles.subheading}>
            Amount (paise): {previewPaise.ok ? previewPaise.paise : "—"} · After a failed submit, retry reuses the frozen idempotency key and body until you abandon or succeed.
          </p>
          <div className={styles.actions}>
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
  );
}