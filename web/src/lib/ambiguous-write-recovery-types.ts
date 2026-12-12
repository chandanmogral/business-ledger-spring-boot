import type { ScopeSelection } from "./access-context-shared";
import type { FrozenWritePayload } from "./client/write-attempt-controller";

export type AmbiguousWriteKind = "event" | "transfer" | "reversal";

export type AmbiguousWriteRecoveryRecord = {
  version: 1;
  kind: AmbiguousWriteKind;
  scope: ScopeSelection;
  frozen: FrozenWritePayload;
  formTaintedAfterAmbiguous: boolean;
};

export type IdempotencyWriteStatus = {
  /** `submitted`: the request was stored and is waiting for approval (not in the ledger yet). */
  status: "unknown" | "committed" | "submitted";
  operation: string | null;
  entryId: string | null;
  ledgerId: string | null;
  transferId: string | null;
  submissionId?: string | null;
};