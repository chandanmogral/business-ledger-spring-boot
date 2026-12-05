import type { WriteResult } from "./financial-write";
import { isWriteConflict, shouldOfferWriteRetry, writeFailureMessage } from "./financial-write";

/** Shared result handling for financial write UIs (keeps pending clearing in the caller's `finally`). */
export type WriteSubmitUiState = {
  error: string | null;
  offerRetry: boolean;
  success: boolean;
};

export function reduceWriteSubmitResult<T>(result: WriteResult<T>): WriteSubmitUiState {
  if (result.ok) {
    return { error: null, offerRetry: false, success: true };
  }
  if (isWriteConflict(result)) {
    return {
      error:
        result.body.message ??
        "This idempotency key was already used with different details. Change the form before submitting again.",
      offerRetry: false,
      success: false,
    };
  }
  return {
    error: writeFailureMessage(result),
    offerRetry: shouldOfferWriteRetry(result),
    success: false,
  };
}