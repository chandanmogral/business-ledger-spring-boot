import type { BusinessAccessRole, ProvisionAssignment } from "./provision-user";

/** A user's current access to one business, as the users directory reports it. */
export type DirectoryAssignment = {
  businessId: string;
  businessName: string;
  role: string;
  ledgerScope: string;
  ledgerIds: string[];
};

/** One write needed to move a user from their current access to the edited access. */
export type AccessChange =
  | { kind: "assign"; businessId: string; role: BusinessAccessRole }
  | { kind: "changeRole"; businessId: string; role: BusinessAccessRole }
  | { kind: "setLedgers"; businessId: string; allLedgers: true }
  | { kind: "setLedgers"; businessId: string; allLedgers: false; ledgerIds: string[] }
  | { kind: "revoke"; businessId: string };

export function toEditable(assignment: DirectoryAssignment): ProvisionAssignment {
  const role = assignment.role as BusinessAccessRole;
  return {
    businessId: assignment.businessId,
    role,
    allLedgers: assignment.ledgerScope !== "SELECTED" || role === "BUSINESS_ADMIN",
    ledgerIds: assignment.ledgerScope === "SELECTED" ? [...assignment.ledgerIds] : [],
  };
}

function sameSet(a: string[], b: string[]): boolean {
  if (a.length !== b.length) return false;
  const set = new Set(a);
  return b.every((id) => set.has(id));
}

/**
 * Lists the writes that turn `before` into `after`, only for businesses in `editable`. A new business
 * is assigned first (the server starts it at every ledger) and then narrowed when ledgers were picked.
 * Narrowing runs before a role change so access never widens past what was asked for.
 */
export function planAccessChanges(
  before: DirectoryAssignment[],
  after: Record<string, ProvisionAssignment>,
  editable: Set<string>,
): AccessChange[] {
  const changes: AccessChange[] = [];
  const current = new Map(before.map((row) => [row.businessId, toEditable(row)]));
  for (const businessId of editable) {
    const was = current.get(businessId);
    const next = after[businessId];
    if (was && !next) {
      changes.push({ kind: "revoke", businessId });
      continue;
    }
    if (!next) continue;
    const nextAll = next.allLedgers || next.role === "BUSINESS_ADMIN";
    if (!was) {
      changes.push({ kind: "assign", businessId, role: next.role });
      if (!nextAll) {
        changes.push({ kind: "setLedgers", businessId, allLedgers: false, ledgerIds: [...new Set(next.ledgerIds)] });
      }
      continue;
    }
    const wasAll = was.allLedgers;
    if (!nextAll && (wasAll || !sameSet(was.ledgerIds, next.ledgerIds))) {
      changes.push({ kind: "setLedgers", businessId, allLedgers: false, ledgerIds: [...new Set(next.ledgerIds)] });
    }
    if (was.role !== next.role) {
      changes.push({ kind: "changeRole", businessId, role: next.role });
    }
    if (nextAll && !wasAll) {
      changes.push({ kind: "setLedgers", businessId, allLedgers: true });
    }
  }
  return changes;
}

/** Problems that stop a save, in plain words; empty when the edit can be saved. */
export function accessProblems(after: Record<string, ProvisionAssignment>): string[] {
  const problems: string[] = [];
  for (const row of Object.values(after)) {
    if (row.role !== "BUSINESS_ADMIN" && !row.allLedgers && row.ledgerIds.length === 0) {
      problems.push("Pick at least one ledger, or choose All ledgers, for each business.");
      break;
    }
  }
  return problems;
}
