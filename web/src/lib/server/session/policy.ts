/** Meaningful activity extends idle deadline only (not absolute). */
export const IDLE_TIMEOUT_MS = 30 * 60 * 1000;
export const ABSOLUTE_SESSION_MS = 24 * 60 * 60 * 1000;
/** Throttle activity persistence to avoid a DB write per UI event. */
export const ACTIVITY_WRITE_THROTTLE_MS = 60 * 1000;
export const REFRESH_LOCK_MS = 10_000;

export function idleExpiresAt(from: Date = new Date()): Date {
  return new Date(from.getTime() + IDLE_TIMEOUT_MS);
}

export function absoluteExpiresAt(from: Date = new Date()): Date {
  return new Date(from.getTime() + ABSOLUTE_SESSION_MS);
}

export function sessionIsExpired(row: {
  revokedAt: Date | null;
  idleExpiresAt: Date;
  absoluteExpiresAt: Date;
  now?: Date;
}): boolean {
  const now = row.now ?? new Date();
  if (row.revokedAt) {
    return true;
  }
  return now >= row.absoluteExpiresAt || now >= row.idleExpiresAt;
}