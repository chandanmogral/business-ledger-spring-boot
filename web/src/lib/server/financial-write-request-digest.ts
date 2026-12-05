import "server-only";
import type { AmbiguousWriteRecoveryRecord } from "@/lib/ambiguous-write-recovery-types";
import { scopeSelectionKey } from "@/lib/recovery-scope";
import { sha256 } from "./crypto";

export function financialWriteRequestDigest(
  record: Pick<AmbiguousWriteRecoveryRecord, "kind" | "scope" | "frozen">,
): string {
  const canonical = JSON.stringify({
    kind: record.kind,
    scope: scopeSelectionKey(record.scope),
    path: record.frozen.path,
    serializedBody: record.frozen.serializedBody,
    idempotencyKey: record.frozen.idempotencyKey,
  });
  return sha256(canonical).toString("hex");
}

export function buildPreWriteRecoveryRecord(params: {
  kind: AmbiguousWriteRecoveryRecord["kind"];
  scope: AmbiguousWriteRecoveryRecord["scope"];
  bffPath: string;
  idempotencyKey: string;
  springBody: unknown;
}): AmbiguousWriteRecoveryRecord {
  const serializedBody = JSON.stringify(params.springBody);
  return {
    version: 1,
    kind: params.kind,
    scope: params.scope,
    frozen: {
      idempotencyKey: params.idempotencyKey,
      serializedBody,
      path: params.bffPath,
    },
    formTaintedAfterAmbiguous: false,
  };
}