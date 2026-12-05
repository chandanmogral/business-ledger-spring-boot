import type { AmbiguousWriteKind, AmbiguousWriteRecoveryRecord } from "../ambiguous-write-recovery-types";
import type { ScopeSelection } from "../access-context-shared";
import type { WriteResult } from "./financial-write";
import { createIdempotencyKey, isWriteRetryable } from "./financial-write";

export type FrozenWritePayload = {
  idempotencyKey: string;
  serializedBody: string;
  path: string;
};

export type WriteAttemptUi = {
  error: string | null;
  offerRetry: boolean;
  requireAbandonAck: boolean;
  ambiguousUncertain: boolean;
};

export const AMBIGUOUS_EDIT_MESSAGE =
  "The prior submission may already have posted. Check ledger history before continuing. To change fields and submit again, abandon the uncertain attempt first.";

export const AMBIGUOUS_BLOCK_MESSAGE =
  "Confirm you have checked the ledger or abandon the uncertain attempt before submitting again.";

export const LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE =
  "The original request for this reserved idempotency key is unknown. Check whether it committed, then abandon before submitting.";

export function serializeWriteBody(body: unknown): string {
  return JSON.stringify(body);
}

/** Controls immutable idempotency key + body pairing for one confirmed write attempt. */
export class WriteAttemptController {
  private frozen: FrozenWritePayload | null = null;
  private ambiguousUncertain = false;
  private formTaintedAfterAmbiguous = false;
  private recoveryKind: AmbiguousWriteKind | null = null;
  private recoveryScope: ScopeSelection | null = null;
  private legacySlotReconciliationOnly = false;
  private currentKey: string;

  constructor(initialKey: string = createIdempotencyKey()) {
    this.currentKey = initialKey;
  }

  get idempotencyKey(): string {
    return this.currentKey;
  }

  snapshot(): WriteAttemptUi {
    return {
      error: null,
      offerRetry: false,
      requireAbandonAck: this.formTaintedAfterAmbiguous,
      ambiguousUncertain: this.ambiguousUncertain,
    };
  }

  /** User edited the form after an ambiguous failure; disable retry and block fresh submit until abandon. */
  onFormEdit(): WriteAttemptUi {
    if (this.ambiguousUncertain && this.frozen != null) {
      this.formTaintedAfterAmbiguous = true;
      return {
        error: AMBIGUOUS_EDIT_MESSAGE,
        offerRetry: false,
        requireAbandonAck: true,
        ambiguousUncertain: true,
      };
    }
    this.rotateKeyForNewDraft();
    return this.snapshot();
  }

  rotateKeyForNewDraft(): void {
    if (this.frozen == null && !this.ambiguousUncertain) {
      this.currentKey = createIdempotencyKey();
    }
  }

  /** Legacy V16 slot without a browser-persisted snapshot — bind abandon/status checks to the reserved key. */
  holdIdempotencyKeyForReconciliation(idempotencyKey: string): void {
    this.currentKey = idempotencyKey;
    this.ambiguousUncertain = true;
    this.legacySlotReconciliationOnly = true;
    this.formTaintedAfterAmbiguous = false;
    this.frozen = null;
    this.recoveryKind = null;
    this.recoveryScope = null;
  }

  get isLegacySlotReconciliationOnly(): boolean {
    return this.legacySlotReconciliationOnly;
  }

  abandonUncertainAttempt(): WriteAttemptUi {
    this.frozen = null;
    this.ambiguousUncertain = false;
    this.legacySlotReconciliationOnly = false;
    this.formTaintedAfterAmbiguous = false;
    this.recoveryKind = null;
    this.recoveryScope = null;
    this.currentKey = createIdempotencyKey();
    return this.snapshot();
  }

  /** Prepare immutable payload for first submit or block if tainted. */
  prepareSubmit(path: string, body: unknown): { ok: true; payload: FrozenWritePayload } | { ok: false; message: string } {
    if (this.legacySlotReconciliationOnly) {
      return { ok: false, message: LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE };
    }
    if (this.formTaintedAfterAmbiguous) {
      return { ok: false, message: AMBIGUOUS_BLOCK_MESSAGE };
    }
    if (this.frozen != null && this.ambiguousUncertain) {
      return { ok: true, payload: this.frozen };
    }
    const payload: FrozenWritePayload = {
      idempotencyKey: this.currentKey,
      serializedBody: serializeWriteBody(body),
      path,
    };
    this.frozen = payload;
    return { ok: true, payload };
  }

  /** Retry must reuse frozen payload exactly (no form rebuild). */
  prepareRetry(): { ok: true; payload: FrozenWritePayload } | { ok: false; message: string } {
    if (this.legacySlotReconciliationOnly) {
      return { ok: false, message: LEGACY_SLOT_RECONCILIATION_BLOCK_MESSAGE };
    }
    if (this.frozen == null) {
      return { ok: false, message: "Nothing to retry." };
    }
    if (this.formTaintedAfterAmbiguous) {
      return { ok: false, message: AMBIGUOUS_BLOCK_MESSAGE };
    }
    return { ok: true, payload: this.frozen };
  }

  applyResult<T>(result: WriteResult<T>): WriteAttemptUi {
    if (result.ok) {
      this.frozen = null;
      this.ambiguousUncertain = false;
      this.legacySlotReconciliationOnly = false;
      this.formTaintedAfterAmbiguous = false;
      this.recoveryKind = null;
      this.recoveryScope = null;
      this.currentKey = createIdempotencyKey();
      return this.snapshot();
    }
    if (isWriteRetryable(result)) {
      this.ambiguousUncertain = Boolean(result.ambiguous ?? true);
      return {
        error: null,
        offerRetry: true,
        requireAbandonAck: this.formTaintedAfterAmbiguous,
        ambiguousUncertain: this.ambiguousUncertain,
      };
    }
    this.frozen = null;
    this.ambiguousUncertain = false;
    this.formTaintedAfterAmbiguous = false;
    return this.snapshot();
  }

  canOfferRetry(offerFromResult: boolean): boolean {
    return offerFromResult && this.frozen != null && !this.formTaintedAfterAmbiguous;
  }

  hasUnresolvedAttempt(): boolean {
    return this.frozen != null && this.ambiguousUncertain;
  }

  exportRecoveryRecord(kind: AmbiguousWriteKind, scope: ScopeSelection): AmbiguousWriteRecoveryRecord | null {
    if (!this.hasUnresolvedAttempt() || this.frozen == null) {
      return null;
    }
    const exportKind = this.recoveryKind ?? kind;
    const exportScope = this.recoveryScope ?? scope;
    return {
      version: 1,
      kind: exportKind,
      scope: exportScope,
      frozen: this.frozen,
      formTaintedAfterAmbiguous: this.formTaintedAfterAmbiguous,
    };
  }

  get recoveredKind(): AmbiguousWriteKind | null {
    return this.recoveryKind;
  }

  get recoveredScope(): ScopeSelection | null {
    return this.recoveryScope;
  }

  restoreFromRecord(record: AmbiguousWriteRecoveryRecord): WriteAttemptUi {
    this.frozen = record.frozen;
    this.currentKey = record.frozen.idempotencyKey;
    this.ambiguousUncertain = true;
    this.legacySlotReconciliationOnly = false;
    this.formTaintedAfterAmbiguous = record.formTaintedAfterAmbiguous;
    this.recoveryKind = record.kind;
    this.recoveryScope = record.scope;
    return {
      error: this.formTaintedAfterAmbiguous ? AMBIGUOUS_EDIT_MESSAGE : null,
      offerRetry: !this.formTaintedAfterAmbiguous,
      requireAbandonAck: this.formTaintedAfterAmbiguous,
      ambiguousUncertain: true,
    };
  }
}