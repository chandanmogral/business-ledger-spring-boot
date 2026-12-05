/** Shared gates for financial write UI when recovery cannot proceed safely. */
export function blocksFinancialWriteNavigation(flags: {
  legacySlotReconciliation: boolean;
  recoveryScopeMismatch: boolean;
  recoveryPersistFailed: boolean;
}): boolean {
  return flags.legacySlotReconciliation || flags.recoveryScopeMismatch || flags.recoveryPersistFailed;
}