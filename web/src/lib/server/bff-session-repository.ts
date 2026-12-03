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
};

const SELECT_COLUMNS = `
  id, user_id, backend_refresh_family_id, credential_ciphertext, credential_key_id,
  csrf_token_hash, created_at, absolute_expires_at, idle_expires_at, last_activity_at,
  revoked_at, refresh_locked_until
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
  };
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