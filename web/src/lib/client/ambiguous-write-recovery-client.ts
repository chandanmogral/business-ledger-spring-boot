import type { ScopeSelection } from "@/lib/access-context-shared";
import type { AmbiguousWriteRecoveryRecord, IdempotencyWriteStatus } from "@/lib/ambiguous-write-recovery-types";
import { getCsrfToken } from "./session-client";
import { financialWriteJson } from "./financial-write";

function scopeQuery(scope: ScopeSelection): string {
  const params = new URLSearchParams();
  if (scope.organizationId) {
    params.set("org", scope.organizationId);
  }
  if (scope.businessIds.length > 0) {
    params.set("business", scope.businessIds.join(","));
  }
  const query = params.toString();
  return query ? `?${query}` : "";
}

export const LEGACY_RECOVERY_UNAVAILABLE_MESSAGE =
  "A prior recovery snapshot could not be verified for this session. Check ledger history; automatic recovery is unavailable.";

export type AmbiguousWriteRecoveryLoadResult = {
  record: AmbiguousWriteRecoveryRecord | null;
  legacyRecoveryInvalidated: boolean;
  unresolvedLegacySlot?: { idempotencyKey: string };
  slotSnapshotKeyMismatch?: boolean;
  message?: string;
};

export async function fetchAmbiguousWriteRecovery(
  scope: ScopeSelection,
): Promise<AmbiguousWriteRecoveryLoadResult> {
  const response = await fetch(`/api/bff/financial/ambiguous-attempt${scopeQuery(scope)}`, {
    method: "GET",
    credentials: "same-origin",
    cache: "no-store",
  });
  if (response.status === 401 || response.status === 403) {
    return { record: null, legacyRecoveryInvalidated: false };
  }
  if (!response.ok) {
    return { record: null, legacyRecoveryInvalidated: false };
  }
  const payload = (await response.json()) as {
    record: AmbiguousWriteRecoveryRecord | null;
    legacyRecoveryInvalidated?: boolean;
    unresolvedLegacySlot?: { idempotencyKey: string };
    slotSnapshotKeyMismatch?: boolean;
    message?: string;
  };
  return {
    record: payload.record,
    legacyRecoveryInvalidated: Boolean(payload.legacyRecoveryInvalidated),
    unresolvedLegacySlot: payload.unresolvedLegacySlot,
    slotSnapshotKeyMismatch: payload.slotSnapshotKeyMismatch,
    message: payload.message,
  };
}

export async function persistAmbiguousWriteRecovery(
  scope: ScopeSelection,
  record: AmbiguousWriteRecoveryRecord,
): Promise<boolean> {
  const result = await financialWriteJson<{ ok: boolean }>(
    "/api/bff/financial/ambiguous-attempt",
    scope,
    record,
    record.frozen.idempotencyKey,
  );
  return result.ok;
}

export async function clearAmbiguousWriteRecovery(
  scope: ScopeSelection,
  idempotencyKey: string,
  options?: { abandon?: boolean },
): Promise<boolean> {
  const csrf = getCsrfToken();
  if (!csrf) {
    return false;
  }
  const key = options?.abandon ? abandonMaintenanceKey(scope) : idempotencyKey;
  const response = await fetch(`/api/bff/financial/ambiguous-attempt${scopeQuery(scope)}`, {
    method: "DELETE",
    credentials: "same-origin",
    cache: "no-store",
    headers: {
      "X-CSRF-Token": csrf,
      "Idempotency-Key": key,
    },
  });
  return response.ok;
}

function abandonMaintenanceKey(scope: ScopeSelection): string {
  return `abandon-${scope.organizationId ?? "none"}-00000001`;
}

export async function fetchIdempotencyWriteStatus(
  scope: ScopeSelection,
  idempotencyKey: string,
): Promise<IdempotencyWriteStatus | null> {
  const response = await fetch(
    `/api/bff/financial/idempotency-keys/${encodeURIComponent(idempotencyKey)}/status${scopeQuery(scope)}`,
    { method: "GET", credentials: "same-origin", cache: "no-store" },
  );
  if (!response.ok) {
    return null;
  }
  return (await response.json()) as IdempotencyWriteStatus;
}

/** Restore server-persisted attempt into a controller after refresh/navigation. */
export function restoreControllerFromServerRecord(
  record: AmbiguousWriteRecoveryRecord,
  createController: (key: string) => import("./write-attempt-controller").WriteAttemptController,
): import("./write-attempt-controller").WriteAttemptController {
  const controller = createController(record.frozen.idempotencyKey);
  controller.restoreFromRecord(record);
  return controller;
}