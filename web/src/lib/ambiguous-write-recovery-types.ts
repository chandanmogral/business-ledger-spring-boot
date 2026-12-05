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
  status: "unknown" | "committed";
  operation: string | null;
  entryId: string | null;
  ledgerId: string | null;
  transferId: string | null;
};