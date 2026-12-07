export type AdminCreateOperation = "CREATE_BUSINESS" | "CREATE_LEDGER" | "CREATE_INVITATION";

export type PendingAdminCreate = {
  operation: AdminCreateOperation;
  organizationId: string;
  idempotencyKey: string;
  body: Record<string, unknown>;
  ambiguous: true;
};

const PREFIX = "bl-admin-create:v1:";

export function adminCreateStorageKey(
  sessionId: string,
  operation: AdminCreateOperation,
  organizationId: string,
): string {
  return `${PREFIX}${sessionId}:${operation}:${organizationId}`;
}

export function isAmbiguousAdminStatus(status: number): boolean {
  return status === 0 || status === 502 || status === 503 || status === 504;
}

export function beginPendingAdminCreate(
  storage: Storage,
  sessionId: string,
  attempt: Omit<PendingAdminCreate, "ambiguous">,
): PendingAdminCreate {
  if (containsInvitationSecret(attempt.body) || containsInvitationSecret(attempt.idempotencyKey)) {
    throw new Error("Refusing to store an invitation secret");
  }
  const pending: PendingAdminCreate = { ...attempt, ambiguous: true };
  storage.setItem(
    adminCreateStorageKey(sessionId, attempt.operation, attempt.organizationId),
    JSON.stringify(pending),
  );
  return pending;
}

export function loadPendingAdminCreate(
  storage: Storage,
  sessionId: string,
  operation: AdminCreateOperation,
  organizationId: string,
): PendingAdminCreate | null {
  const raw = storage.getItem(adminCreateStorageKey(sessionId, operation, organizationId));
  if (!raw) {
    return null;
  }
  try {
    const parsed = JSON.parse(raw) as PendingAdminCreate;
    if (
      parsed.operation !== operation ||
      parsed.organizationId !== organizationId ||
      typeof parsed.idempotencyKey !== "string" ||
      parsed.idempotencyKey.length < 8 ||
      !parsed.body ||
      typeof parsed.body !== "object" ||
      containsInvitationSecret(parsed.body)
    ) {
      return null;
    }
    return { ...parsed, ambiguous: true };
  } catch {
    return null;
  }
}

export function clearPendingAdminCreate(
  storage: Storage,
  sessionId: string,
  operation: AdminCreateOperation,
  organizationId: string,
): void {
  storage.removeItem(adminCreateStorageKey(sessionId, operation, organizationId));
}

export function clearAllAdminCreateAttempts(storage: Storage): void {
  const keys: string[] = [];
  for (let index = 0; index < storage.length; index += 1) {
    const key = storage.key(index);
    if (key?.startsWith(PREFIX)) {
      keys.push(key);
    }
  }
  for (const key of keys) {
    storage.removeItem(key);
  }
}

function containsInvitationSecret(value: unknown): boolean {
  if (Array.isArray(value)) {
    return value.some(containsInvitationSecret);
  }
  if (value && typeof value === "object") {
    return Object.entries(value).some(
      ([key, nested]) =>
        key === "invitationToken" || key === "invitationAcceptUrl" || containsInvitationSecret(nested),
    );
  }
  return false;
}
