export function hasWriteCapability(capabilities: string[], token: string): boolean {
  return capabilities.includes(token);
}

export function canPostLedgerEntry(capabilities: string[]): boolean {
  return hasWriteCapability(capabilities, "write.ledger_entry");
}

export function canTransfer(capabilities: string[]): boolean {
  return hasWriteCapability(capabilities, "write.transfer");
}

export function canReverse(capabilities: string[]): boolean {
  return hasWriteCapability(capabilities, "write.reversal");
}