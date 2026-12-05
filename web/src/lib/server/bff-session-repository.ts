import "server-only";
import { getDbPool } from "./db";

export type BffSessionRow = {
  id: string;
  userId: string;
  backendRefreshFamilyId: string;
  credentialCiphertext: Buffer;
  credentialKeyId: string;
  csrfTokenHash: Buffer;
  createdAt: Date;
  absoluteExpiresAt: Date;
  idleExpiresAt: Date;
  lastActivityAt: Date;
  revokedAt: Date | null;
  refreshLockedUntil: Date | null;
  ambiguousWriteCiphertext: Buffer | null;
  ambiguousWriteSlotKey: string | null;
  ambiguousWriteRequestDigest: string | null;
};

const SELECT_COLUMNS = `
  id, user_id, backend_refresh_family_id, credential_ciphertext, credential_key_id,
  csrf_token_hash, created_at, absolute_expires_at, idle_expires_at, last_activity_at,
  revoked_at, refresh_locked_until, ambiguous_write_ciphertext, ambiguous_write_slot_key,
  ambiguous_write_request_digest
`;

function mapRow(row: Record<string, unknown>): BffSessionRow {
  return {
    id: String(row.id),
    userId: String(row.user_id),
    backendRefreshFamilyId: String(row.backend_refresh_family_id),
    credentialCiphertext: row.credential_ciphertext as Buffer,
    credentialKeyId: String(row.credential_key_id),
    csrfTokenHash: row.csrf_token_hash as Buffer,
    createdAt: row.created_at as Date,
    absoluteExpiresAt: row.absolute_expires_at as Date,
    idleExpiresAt: row.idle_expires_at as Date,
    lastActivityAt: row.last_activity_at as Date,
    revokedAt: (row.revoked_at as Date | null) ?? null,
    refreshLockedUntil: (row.refresh_locked_until as Date | null) ?? null,
    ambiguousWriteCiphertext: (row.ambiguous_write_ciphertext as Buffer | null) ?? null,
    ambiguousWriteSlotKey: (row.ambiguous_write_slot_key as string | null) ?? null,
    ambiguousWriteRequestDigest: (row.ambiguous_write_request_digest as string | null) ?? null,
  };
}

export type ReservePersistAmbiguousWriteResult =
  | { outcome: "reserved" }
  | { outcome: "matched" }
  | { outcome: "conflicted_key" }
  | { outcome: "conflicted_body" }
  | { outcome: "unresolved_legacy_slot" }
  | { outcome: "session_missing" };

export async function reserveAndPersistAmbiguousWrite(
  sessionId: string,
  idempotencyKey: string,
  requestDigest: string,
  ciphertext: Buffer,
): Promise<ReservePersistAmbiguousWriteResult> {
  const client = await getDbPool().connect();
  try {
    await client.query("BEGIN");
    const locked = await client.query(
      `
      SELECT ambiguous_write_slot_key, ambiguous_write_request_digest, ambiguous_write_ciphertext
      FROM web_bff.session
      WHERE id = $1 AND revoked_at IS NULL
      FOR UPDATE
      `,
      [sessionId],
    );
    if (!locked.rows[0]) {
      await client.query("ROLLBACK");
      return { outcome: "session_missing" };
    }
    const currentKey = (locked.rows[0].ambiguous_write_slot_key as string | null) ?? null;
    const currentDigest = (locked.rows[0].ambiguous_write_request_digest as string | null) ?? null;
    if (currentKey === null) {
      const updated = await client.query(
        `
        UPDATE web_bff.session
        SET ambiguous_write_slot_key = $2,
            ambiguous_write_request_digest = $3,
            ambiguous_write_ciphertext = $4
        WHERE id = $1
          AND revoked_at IS NULL
          AND ambiguous_write_slot_key IS NULL
        `,
        [sessionId, idempotencyKey, requestDigest, ciphertext],
      );
      if ((updated.rowCount ?? 0) !== 1) {
        await client.query("ROLLBACK");
        return { outcome: "conflicted_key" };
      }
      await client.query("COMMIT");
      return { outcome: "reserved" };
    }
    if (currentKey !== idempotencyKey) {
      await client.query("ROLLBACK");
      return { outcome: "conflicted_key" };
    }
    if (currentDigest === null) {
      const existingCiphertext = locked.rows[0].ambiguous_write_ciphertext as Buffer | null;
      if (existingCiphertext == null) {
        await client.query("ROLLBACK");
        return { outcome: "unresolved_legacy_slot" };
      }
      const upgraded = await client.query(
        `
        UPDATE web_bff.session
        SET ambiguous_write_request_digest = $3,
            ambiguous_write_ciphertext = $4
        WHERE id = $1
          AND revoked_at IS NULL
          AND ambiguous_write_slot_key = $2
          AND ambiguous_write_request_digest IS NULL
          AND ambiguous_write_ciphertext IS NOT NULL
        `,
        [sessionId, idempotencyKey, requestDigest, ciphertext],
      );
      if ((upgraded.rowCount ?? 0) !== 1) {
        await client.query("ROLLBACK");
        return { outcome: "conflicted_body" };
      }
      await client.query("COMMIT");
      return { outcome: "matched" };
    }
    if (currentDigest !== requestDigest) {
      await client.query("ROLLBACK");
      return { outcome: "conflicted_body" };
    }
    const refreshed = await client.query(
      `
      UPDATE web_bff.session
      SET ambiguous_write_ciphertext = $4
      WHERE id = $1
        AND revoked_at IS NULL
        AND ambiguous_write_slot_key = $2
        AND ambiguous_write_request_digest = $3
      `,
      [sessionId, idempotencyKey, requestDigest, ciphertext],
    );
    if ((refreshed.rowCount ?? 0) !== 1) {
      await client.query("ROLLBACK");
      return { outcome: "conflicted_body" };
    }
    await client.query("COMMIT");
    return { outcome: "matched" };
  } catch (error) {
    await client.query("ROLLBACK");
    throw error;
  } finally {
    client.release();
  }
}

export async function casUpdateAmbiguousWriteCiphertext(
  sessionId: string,
  idempotencyKey: string,
  requestDigest: string,
  ciphertext: Buffer,
): Promise<boolean> {
  const pool = getDbPool();
  const updated = await pool.query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_ciphertext = $4
    WHERE id = $1
      AND revoked_at IS NULL
      AND ambiguous_write_slot_key = $2
      AND ambiguous_write_request_digest = $3
    `,
    [sessionId, idempotencyKey, requestDigest, ciphertext],
  );
  if ((updated.rowCount ?? 0) === 1) {
    return true;
  }
  const legacy = await pool.query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_ciphertext = $4,
        ambiguous_write_request_digest = $3
    WHERE id = $1
      AND revoked_at IS NULL
      AND ambiguous_write_slot_key = $2
      AND ambiguous_write_request_digest IS NULL
      AND ambiguous_write_ciphertext IS NOT NULL
    `,
    [sessionId, idempotencyKey, requestDigest, ciphertext],
  );
  return (legacy.rowCount ?? 0) === 1;
}

export async function casBackfillAmbiguousWriteRequestDigest(
  sessionId: string,
  idempotencyKey: string,
  requestDigest: string,
): Promise<boolean> {
  const result = await getDbPool().query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_request_digest = $3
    WHERE id = $1
      AND revoked_at IS NULL
      AND ambiguous_write_slot_key = $2
      AND ambiguous_write_request_digest IS NULL
    `,
    [sessionId, idempotencyKey, requestDigest],
  );
  return (result.rowCount ?? 0) === 1;
}

export async function casClearAmbiguousWriteLegacyV16Slot(
  sessionId: string,
  idempotencyKey: string,
): Promise<boolean> {
  const result = await getDbPool().query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_slot_key = NULL,
        ambiguous_write_request_digest = NULL,
        ambiguous_write_ciphertext = NULL
    WHERE id = $1
      AND revoked_at IS NULL
      AND ambiguous_write_slot_key = $2
      AND ambiguous_write_request_digest IS NULL
    `,
    [sessionId, idempotencyKey],
  );
  return (result.rowCount ?? 0) === 1;
}

export async function isAmbiguousWriteStateEmpty(sessionId: string): Promise<boolean> {
  const result = await getDbPool().query(
    `
    SELECT ambiguous_write_slot_key, ambiguous_write_request_digest,
           (ambiguous_write_ciphertext IS NOT NULL) AS has_ciphertext
    FROM web_bff.session
    WHERE id = $1
    `,
    [sessionId],
  );
  if (!result.rows[0]) {
    return false;
  }
  const row = result.rows[0];
  return (
    row.ambiguous_write_slot_key == null &&
    row.ambiguous_write_request_digest == null &&
    row.has_ciphertext === false
  );
}

export async function casClearAmbiguousWriteState(
  sessionId: string,
  idempotencyKey: string,
  requestDigest: string,
): Promise<boolean> {
  const result = await getDbPool().query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_slot_key = NULL,
        ambiguous_write_request_digest = NULL,
        ambiguous_write_ciphertext = NULL
    WHERE id = $1
      AND ambiguous_write_slot_key = $2
      AND ambiguous_write_request_digest = $3
    `,
    [sessionId, idempotencyKey, requestDigest],
  );
  return (result.rowCount ?? 0) === 1;
}

export async function updateAmbiguousWriteCiphertext(
  sessionId: string,
  ciphertext: Buffer | null,
): Promise<void> {
  await getDbPool().query(`UPDATE web_bff.session SET ambiguous_write_ciphertext = $2 WHERE id = $1`, [
    sessionId,
    ciphertext,
  ]);
}

export async function findAmbiguousWriteColumnsBySessionId(
  sessionId: string,
): Promise<{
  ambiguousWriteSlotKey: string | null;
  ambiguousWriteRequestDigest: string | null;
  ambiguousWriteCiphertext: Buffer | null;
} | null> {
  const result = await getDbPool().query(
    `
    SELECT ambiguous_write_slot_key, ambiguous_write_request_digest, ambiguous_write_ciphertext
    FROM web_bff.session
    WHERE id = $1 AND revoked_at IS NULL
    `,
    [sessionId],
  );
  if (!result.rows[0]) {
    return null;
  }
  const row = result.rows[0];
  return {
    ambiguousWriteSlotKey: (row.ambiguous_write_slot_key as string | null) ?? null,
    ambiguousWriteRequestDigest: (row.ambiguous_write_request_digest as string | null) ?? null,
    ambiguousWriteCiphertext: (row.ambiguous_write_ciphertext as Buffer | null) ?? null,
  };
}

/** Drop legacy unbound ciphertext only when slot, digest, and ciphertext bytes are unchanged since the read. */
export async function casClearAmbiguousWriteCiphertextIfUnchanged(
  sessionId: string,
  expectedCiphertext: Buffer,
  expectedSlotKey: string | null,
  expectedRequestDigest: string | null,
): Promise<boolean> {
  const result = await getDbPool().query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_ciphertext = NULL
    WHERE id = $1
      AND revoked_at IS NULL
      AND ambiguous_write_ciphertext = $2
      AND ambiguous_write_slot_key IS NOT DISTINCT FROM $3
      AND ambiguous_write_request_digest IS NOT DISTINCT FROM $4
    `,
    [sessionId, expectedCiphertext, expectedSlotKey, expectedRequestDigest],
  );
  return (result.rowCount ?? 0) === 1;
}

export async function clearAmbiguousWriteState(sessionId: string): Promise<void> {
  await getDbPool().query(
    `
    UPDATE web_bff.session
    SET ambiguous_write_slot_key = NULL,
        ambiguous_write_request_digest = NULL,
        ambiguous_write_ciphertext = NULL
    WHERE id = $1
    `,
    [sessionId],
  );
}

export async function insertBffSession(params: {
  tokenHash: Buffer;
  userId: string;
  backendRefreshFamilyId: string;
  credentialCiphertext: Buffer;
  credentialKeyId: string;
  csrfTokenHash: Buffer;
  absoluteExpiresAt: Date;
  idleExpiresAt: Date;
}): Promise<BffSessionRow> {
  const result = await getDbPool().query(
    `
    INSERT INTO web_bff.session (
      token_hash, user_id, backend_refresh_family_id, credential_ciphertext,
      credential_key_id, csrf_token_hash, absolute_expires_at, idle_expires_at
    ) VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
    RETURNING ${SELECT_COLUMNS}
    `,
    [
      params.tokenHash,
      params.userId,
      params.backendRefreshFamilyId,
      params.credentialCiphertext,
      params.credentialKeyId,
      params.csrfTokenHash,
      params.absoluteExpiresAt,
      params.idleExpiresAt,
    ],
  );
  return mapRow(result.rows[0]);
}

export async function findBffSessionByTokenHashForUpdate(tokenHash: Buffer): Promise<BffSessionRow | null> {
  const result = await getDbPool().query(
    `
    SELECT ${SELECT_COLUMNS}
    FROM web_bff.session
    WHERE token_hash = $1
    FOR UPDATE
    `,
    [tokenHash],
  );
  return result.rows[0] ? mapRow(result.rows[0]) : null;
}

export async function findBffSessionByTokenHash(tokenHash: Buffer): Promise<BffSessionRow | null> {
  const result = await getDbPool().query(
    `
    SELECT ${SELECT_COLUMNS}
    FROM web_bff.session
    WHERE token_hash = $1
      AND revoked_at IS NULL
      AND idle_expires_at > NOW()
      AND absolute_expires_at > NOW()
    `,
    [tokenHash],
  );
  return result.rows[0] ? mapRow(result.rows[0]) : null;
}

export async function updateBffSessionCredentials(
  id: string,
  credentialCiphertext: Buffer,
  credentialKeyId: string,
): Promise<void> {
  await getDbPool().query(
    `UPDATE web_bff.session SET credential_ciphertext = $2, credential_key_id = $3 WHERE id = $1`,
    [id, credentialCiphertext, credentialKeyId],
  );
}

export async function updateBffSessionActivity(id: string, idleExpiresAt: Date, lastActivityAt: Date): Promise<void> {
  await getDbPool().query(
    `
    UPDATE web_bff.session
    SET idle_expires_at = $2, last_activity_at = $3
    WHERE id = $1 AND revoked_at IS NULL
    `,
    [id, idleExpiresAt, lastActivityAt],
  );
}

export async function revokeBffSession(id: string): Promise<void> {
  await getDbPool().query(`UPDATE web_bff.session SET revoked_at = NOW() WHERE id = $1 AND revoked_at IS NULL`, [
    id,
  ]);
}

export async function tryAcquireRefreshLock(id: string, until: Date): Promise<boolean> {
  const result = await getDbPool().query(
    `
    UPDATE web_bff.session
    SET refresh_locked_until = $2
    WHERE id = $1
      AND revoked_at IS NULL
      AND (refresh_locked_until IS NULL OR refresh_locked_until < NOW())
    `,
    [id, until],
  );
  return (result.rowCount ?? 0) === 1;
}

export async function releaseRefreshLock(id: string): Promise<void> {
  await getDbPool().query(`UPDATE web_bff.session SET refresh_locked_until = NULL WHERE id = $1`, [id]);
}

export async function updateBffSessionCsrfToken(id: string, csrfTokenHash: Buffer): Promise<void> {
  await getDbPool().query(`UPDATE web_bff.session SET csrf_token_hash = $2 WHERE id = $1`, [id, csrfTokenHash]);
}