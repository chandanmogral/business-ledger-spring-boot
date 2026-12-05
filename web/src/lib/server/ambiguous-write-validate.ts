import "server-only";
import type { ScopeSelection } from "@/lib/access-context-shared";
import type { AmbiguousWriteKind, AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";

const RECOVERY_VERSION = 1;
const MIN_IDEMPOTENCY_LEN = 8;
const MAX_IDEMPOTENCY_LEN = 200;
const MAX_SERIALIZED_BODY_BYTES = 4096;
const UUID_RE =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

const ALLOWED_KINDS = new Set<AmbiguousWriteKind>(["event", "transfer", "reversal"]);

type ParsedPath =
  | { kind: "event"; ledgerId: string }
  | { kind: "transfer" }
  | { kind: "reversal"; ledgerId: string; entryId: string };

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function scopeMatchesRecord(recordScope: ScopeSelection, activeScope: ScopeSelection): boolean {
  if (recordScope.organizationId !== activeScope.organizationId) {
    return false;
  }
  const recordBusiness = [...recordScope.businessIds].sort().join(",");
  const activeBusiness = [...activeScope.businessIds].sort().join(",");
  return recordBusiness === activeBusiness;
}

function parseAllowedPath(path: string): ParsedPath | null {
  if (path === "/api/bff/financial/transfers") {
    return { kind: "transfer" };
  }
  const eventMatch = /^\/api\/bff\/financial\/ledgers\/([^/]+)\/events$/.exec(path);
  if (eventMatch && UUID_RE.test(eventMatch[1])) {
    return { kind: "event", ledgerId: eventMatch[1] };
  }
  const reverseMatch = /^\/api\/bff\/financial\/ledgers\/([^/]+)\/entries\/([^/]+)\/reverse$/.exec(path);
  if (
    reverseMatch &&
    UUID_RE.test(reverseMatch[1]) &&
    UUID_RE.test(reverseMatch[2])
  ) {
    return { kind: "reversal", ledgerId: reverseMatch[1], entryId: reverseMatch[2] };
  }
  return null;
}

function validateBodyShape(kind: AmbiguousWriteKind, parsed: unknown): boolean {
  if (!isPlainObject(parsed)) {
    return false;
  }
  if (kind === "event") {
    return (
      typeof parsed.eventType === "string" &&
      typeof parsed.amountPaise === "string" &&
      typeof parsed.entryDate === "string" &&
      typeof parsed.description === "string"
    );
  }
  if (kind === "transfer") {
    return (
      typeof parsed.sourceLedgerId === "string" &&
      UUID_RE.test(parsed.sourceLedgerId) &&
      typeof parsed.destinationLedgerId === "string" &&
      UUID_RE.test(parsed.destinationLedgerId) &&
      typeof parsed.amountPaise === "string" &&
      typeof parsed.entryDate === "string" &&
      typeof parsed.description === "string"
    );
  }
  return (
    typeof parsed.description === "string" &&
    typeof parsed.reason === "string"
  );
}

const RECORD_KEYS = new Set(["version", "kind", "scope", "frozen", "formTaintedAfterAmbiguous"]);

/**
 * Returns an error message when invalid, or null when the record is safe to persist.
 */
export function validateAmbiguousWriteRecoveryRecord(
  raw: unknown,
  activeScope: ScopeSelection,
): string | null {
  if (!isPlainObject(raw)) {
    return "Invalid record";
  }
  for (const key of Object.keys(raw)) {
    if (!RECORD_KEYS.has(key)) {
      return "Unknown field";
    }
  }
  const version = raw.version;
  if (version !== RECOVERY_VERSION) {
    return "Unsupported version";
  }
  const kind = raw.kind;
  if (typeof kind !== "string" || !ALLOWED_KINDS.has(kind as AmbiguousWriteKind)) {
    return "Unsupported kind";
  }
  const scope = raw.scope;
  if (!isPlainObject(scope) || typeof scope.organizationId !== "string" || !Array.isArray(scope.businessIds)) {
    return "Invalid scope";
  }
  if (!scopeMatchesRecord(scope as ScopeSelection, activeScope)) {
    return "Scope mismatch";
  }
  const frozen = raw.frozen;
  if (!isPlainObject(frozen)) {
    return "Invalid frozen payload";
  }
  const frozenKeys = new Set(Object.keys(frozen));
  if (!frozenKeys.has("idempotencyKey") || !frozenKeys.has("serializedBody") || !frozenKeys.has("path")) {
    return "Invalid frozen payload";
  }
  if (frozenKeys.size !== 3) {
    return "Unknown frozen field";
  }
  const idempotencyKey = frozen.idempotencyKey;
  const serializedBody = frozen.serializedBody;
  const path = frozen.path;
  if (
    typeof idempotencyKey !== "string" ||
    idempotencyKey.length < MIN_IDEMPOTENCY_LEN ||
    idempotencyKey.length > MAX_IDEMPOTENCY_LEN
  ) {
    return "Invalid idempotency key";
  }
  if (typeof path !== "string" || typeof serializedBody !== "string") {
    return "Invalid frozen payload";
  }
  if (Buffer.byteLength(serializedBody, "utf8") > MAX_SERIALIZED_BODY_BYTES) {
    return "Payload too large";
  }
  let parsedBody: unknown;
  try {
    parsedBody = JSON.parse(serializedBody);
  } catch {
    return "Invalid serialized body";
  }
  const parsedPath = parseAllowedPath(path);
  if (!parsedPath || parsedPath.kind !== kind) {
    return "Path does not match kind";
  }
  if (!validateBodyShape(kind as AmbiguousWriteKind, parsedBody)) {
    return "Body shape invalid";
  }
  if (typeof raw.formTaintedAfterAmbiguous !== "boolean") {
    return "Invalid taint flag";
  }
  return null;
}

export function validateAmbiguousRecoveryRecordStructure(
  record: AmbiguousWriteRecoveryRecord,
  activeScope: ScopeSelection,
): string | null {
  return validateAmbiguousWriteRecoveryRecord(record, activeScope);
}