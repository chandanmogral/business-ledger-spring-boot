import { parseExportCreateBody, canonicalExportBody, type ExportCreateBody } from "./export-contract";

export type PendingExportCreate = {
  sessionId: string;
  organizationId: string;
  businessIds: string[];
  idempotencyKey: string;
  body: ExportCreateBody;
  ambiguous: true;
};

export type ExportAttemptScope = {
  sessionId: string;
  organizationId: string;
  businessIds: string[];
};

const PREFIX = "bl-export-create:v1:";
const FORBIDDEN_KEYS = ["downloadurl", "csv", "authorization", "accesstoken", "refreshtoken", "artifacturl", "storagekey"];

export function exportCreateStorageKey(sessionId: string, organizationId: string): string {
  return `${PREFIX}${sessionId}:${organizationId}`;
}

export function beginExportCreate(
  storage: Storage,
  scope: ExportAttemptScope,
  body: ExportCreateBody,
  newKey: () => string = () => crypto.randomUUID(),
): { ok: true; attempt: PendingExportCreate } | { ok: false; attempt: PendingExportCreate } {
  const existing = loadExportCreate(storage, scope.sessionId, scope.organizationId);
  if (existing && sameAttempt(existing, scope, body)) {
    return { ok: true, attempt: existing };
  }
  if (existing) {
    return { ok: false, attempt: existing };
  }
  const attempt: PendingExportCreate = {
    sessionId: scope.sessionId,
    organizationId: scope.organizationId,
    businessIds: sortedIds(scope.businessIds),
    idempotencyKey: newKey(),
    body,
    ambiguous: true,
  };
  if (!safeToStore(attempt)) {
    throw new Error("Refusing to store export contents");
  }
  storage.setItem(exportCreateStorageKey(scope.sessionId, scope.organizationId), JSON.stringify(attempt));
  return { ok: true, attempt };
}

export function loadExportCreate(
  storage: Storage,
  sessionId: string,
  organizationId: string,
): PendingExportCreate | null {
  const raw = storage.getItem(exportCreateStorageKey(sessionId, organizationId));
  if (!raw) {
    return null;
  }
  try {
    const parsed = JSON.parse(raw) as PendingExportCreate;
    const body = parseExportCreateBody(parsed.body);
    if (
      parsed.sessionId !== sessionId ||
      parsed.organizationId !== organizationId ||
      typeof parsed.idempotencyKey !== "string" ||
      parsed.idempotencyKey.length < 8 ||
      parsed.idempotencyKey.length > 200 ||
      !body.ok ||
      !Array.isArray(parsed.businessIds) ||
      containsForbiddenExportMaterial(parsed)
    ) {
      storage.removeItem(exportCreateStorageKey(sessionId, organizationId));
      return null;
    }
    return {
      sessionId,
      organizationId,
      businessIds: sortedIds(parsed.businessIds),
      idempotencyKey: parsed.idempotencyKey,
      body: body.body,
      ambiguous: true,
    };
  } catch {
    storage.removeItem(exportCreateStorageKey(sessionId, organizationId));
    return null;
  }
}

export function confirmExportCreate(
  storage: Storage,
  scope: ExportAttemptScope,
  idempotencyKey: string,
): void {
  const pending = loadExportCreate(storage, scope.sessionId, scope.organizationId);
  if (pending?.idempotencyKey === idempotencyKey) {
    storage.removeItem(exportCreateStorageKey(scope.sessionId, scope.organizationId));
  }
}

export function discardExportCreate(storage: Storage, scope: ExportAttemptScope): void {
  storage.removeItem(exportCreateStorageKey(scope.sessionId, scope.organizationId));
}

export function clearExportCreatesForOtherSessions(storage: Storage, sessionId: string): void {
  const keys: string[] = [];
  for (let index = 0; index < storage.length; index += 1) {
    const key = storage.key(index);
    if (key?.startsWith(PREFIX) && !key.startsWith(`${PREFIX}${sessionId}:`)) {
      keys.push(key);
    }
  }
  for (const key of keys) {
    storage.removeItem(key);
  }
}

export function clearAllExportCreateAttempts(storage: Storage): void {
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

export function exportAttemptUsesPersistentStorage(): boolean {
  return true;
}

function sameAttempt(pending: PendingExportCreate, scope: ExportAttemptScope, body: ExportCreateBody): boolean {
  return (
    pending.organizationId === scope.organizationId &&
    sameIds(pending.businessIds, scope.businessIds) &&
    canonicalExportBody(pending.body) === canonicalExportBody(body)
  );
}

function sameIds(left: string[], right: string[]): boolean {
  const a = sortedIds(left);
  const b = sortedIds(right);
  return a.length === b.length && a.every((id, index) => id === b[index]);
}

function sortedIds(ids: string[]): string[] {
  return [...ids].sort();
}

function safeToStore(attempt: PendingExportCreate): boolean {
  return !containsForbiddenExportMaterial(attempt);
}

function containsForbiddenExportMaterial(value: unknown): boolean {
  if (Array.isArray(value)) {
    return value.some(containsForbiddenExportMaterial);
  }
  if (value && typeof value === "object") {
    return Object.entries(value).some(([key, nested]) => {
      if (FORBIDDEN_KEYS.includes(key.toLowerCase())) {
        return true;
      }
      return containsForbiddenExportMaterial(nested);
    });
  }
  return false;
}
