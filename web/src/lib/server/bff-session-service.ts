import "server-only";
import {
  decryptAesGcm,
  decodeSessionKey,
  encryptAesGcm,
  newOpaqueToken,
  sha256,
} from "./crypto";
import { getBffServerConfig } from "./env";
import {
  findBffSessionByTokenHash,
  findBffSessionByTokenHashForUpdate,
  insertBffSession,
  releaseRefreshLock,
  revokeBffSession,
  tryAcquireRefreshLock,
  clearAmbiguousWriteState,
  updateBffSessionActivity,
  updateBffSessionCredentials,
  type BffSessionRow,
} from "./bff-session-repository";
import {
  absoluteExpiresAt,
  idleExpiresAt,
  sessionIsExpired,
  ACTIVITY_WRITE_THROTTLE_MS,
  REFRESH_LOCK_MS,
} from "./session/policy";
import {
  SpringApiError,
  springLogout,
  springMe,
  springRefresh,
  type SpringMeResponse,
  type SpringTokenResponse,
} from "./spring-api";

export type StoredCredentials = {
  accessToken: string;
  accessExpiresAt: string;
  refreshToken: string;
  passwordChangeRequired?: boolean;
  passwordReminderDismissed?: boolean;
  /** "Not now" on the passkey prompt: hidden for the rest of this sign-in only. */
  passkeyPromptSkipped?: boolean;
  realm?: "tenant" | "platform";
};

/** Onboarding prompts state: saved choices from the API plus skips for the current sign-in. */
export type SessionOnboarding = {
  tourCompleted: boolean;
  passwordReminderMuted: boolean;
  passkeyReminderMuted: boolean;
  hasPasskey: boolean;
  passkeyPromptSkipped: boolean;
};

export type SessionFlagPatch = Partial<
  Pick<StoredCredentials, "passwordReminderDismissed" | "passkeyPromptSkipped">
>;

export type SafeSessionView =
  | {
      authenticated: false;
      expiredReason?: "idle" | "absolute";
    }
  | {
      authenticated: true;
      expiredReason?: undefined;
      user: {
        userId: string;
        loginEmail: string;
        displayName: string;
        status: string;
      };
      csrfToken?: string;
      absoluteExpiresAt: string;
      idleExpiresAt: string;
      sessionId: string;
      passwordChangeRequired?: boolean;
      passwordReminderDismissed?: boolean;
      onboarding?: SessionOnboarding;
      realm?: "tenant" | "platform";
    };

function encryptCredentials(credentials: StoredCredentials): Buffer {
  const { sessionEncryptionKeyBase64, sessionEncryptionKeyId } = getBffServerConfig();
  void sessionEncryptionKeyId;
  const key = decodeSessionKey(sessionEncryptionKeyBase64);
  return encryptAesGcm(JSON.stringify(credentials), key);
}

function decryptCredentials(row: BffSessionRow): StoredCredentials {
  const key = decodeSessionKey(getBffServerConfig().sessionEncryptionKeyBase64);
  const json = decryptAesGcm(row.credentialCiphertext, key);
  return JSON.parse(json) as StoredCredentials;
}

function accessNeedsRefresh(credentials: StoredCredentials, skewSeconds = 30): boolean {
  const exp = Date.parse(credentials.accessExpiresAt);
  return Number.isNaN(exp) || exp <= Date.now() + skewSeconds * 1000;
}

export async function createBffSessionAfterPasskey(
  me: SpringMeResponse,
  tokens: SpringTokenResponse,
  flags?: { passwordChangeRequired?: boolean; realm?: "tenant" | "platform" },
): Promise<{
  sessionToken: string;
  csrfToken: string;
  absoluteExpiresAt: string;
  idleExpiresAt: string;
  view: SafeSessionView;
}> {
  const sessionToken = newOpaqueToken();
  const csrfToken = newOpaqueToken();
  const tokenHash = sha256(sessionToken);
  const familyId = tokens.refreshTokenFamilyId;
  if (!familyId) {
    throw new SpringApiError(401);
  }
  const credentials: StoredCredentials = {
    accessToken: tokens.accessToken,
    accessExpiresAt: tokens.accessExpiresAt,
    refreshToken: tokens.refreshToken,
    passwordChangeRequired: flags?.passwordChangeRequired === true,
    realm: flags?.realm === "platform" ? "platform" : "tenant",
  };
  const createdAt = new Date();
  const row = await insertBffSession({
    tokenHash,
    userId: me.userId,
    backendRefreshFamilyId: familyId,
    credentialCiphertext: encryptCredentials(credentials),
    credentialKeyId: getBffServerConfig().sessionEncryptionKeyId,
    csrfTokenHash: sha256(csrfToken),
    absoluteExpiresAt: absoluteExpiresAt(createdAt),
    idleExpiresAt: idleExpiresAt(createdAt),
  });
  const absolute = row.absoluteExpiresAt.toISOString();
  const idle = row.idleExpiresAt.toISOString();
  return {
    sessionToken,
    csrfToken,
    absoluteExpiresAt: absolute,
    idleExpiresAt: idle,
    view: {
      authenticated: true,
      csrfToken,
      user: {
        userId: me.userId,
        loginEmail: me.loginEmail,
        displayName: me.displayName,
        status: me.status,
      },
      absoluteExpiresAt: absolute,
      idleExpiresAt: idle,
      sessionId: row.id,
      passwordChangeRequired: credentials.passwordChangeRequired === true,
      realm: credentials.realm,
    },
  };
}

export async function replaceBffSessionCredentials(
  sessionId: string,
  tokens: SpringTokenResponse,
  flags: { passwordChangeRequired: boolean; realm: "tenant" | "platform" },
): Promise<void> {
  const next: StoredCredentials = {
    accessToken: tokens.accessToken,
    accessExpiresAt: tokens.accessExpiresAt,
    refreshToken: tokens.refreshToken,
    passwordChangeRequired: flags.passwordChangeRequired,
    realm: flags.realm,
  };
  await updateBffSessionCredentials(sessionId, encryptCredentials(next), getBffServerConfig().sessionEncryptionKeyId);
}

export async function dismissPasswordReminder(sessionId: string, credentials: StoredCredentials): Promise<void> {
  await updateSessionFlags(sessionId, credentials, { passwordReminderDismissed: true });
}

/** Records per-sign-in prompt choices (skips) in the encrypted session credentials. */
export async function updateSessionFlags(
  sessionId: string,
  credentials: StoredCredentials,
  patch: SessionFlagPatch,
): Promise<void> {
  const next: StoredCredentials = { ...credentials, ...patch };
  await updateBffSessionCredentials(sessionId, encryptCredentials(next), getBffServerConfig().sessionEncryptionKeyId);
}

export function sessionOnboarding(me: SpringMeResponse, credentials: StoredCredentials): SessionOnboarding {
  return {
    tourCompleted: me.onboarding?.tourCompleted === true,
    passwordReminderMuted: me.onboarding?.passwordReminderMuted === true,
    passkeyReminderMuted: me.onboarding?.passkeyReminderMuted === true,
    hasPasskey: me.onboarding?.hasPasskey === true,
    passkeyPromptSkipped: credentials.passkeyPromptSkipped === true,
  };
}

export async function loadSessionByCookieToken(sessionToken: string): Promise<BffSessionRow | null> {
  return findBffSessionByTokenHash(sha256(sessionToken));
}

export async function resolveSessionView(
  sessionToken: string,
  recordActivity: boolean,
): Promise<{ row: BffSessionRow | null; view: SafeSessionView; credentials: StoredCredentials | null }> {
  const row = await findBffSessionByTokenHash(sha256(sessionToken));
  if (!row) {
    return { row: null, view: { authenticated: false }, credentials: null };
  }
  const now = new Date();
  if (sessionIsExpired({ ...row, now })) {
    const reason = now >= row.absoluteExpiresAt ? "absolute" : "idle";
    await revokeBffSession(row.id);
    return {
      row: null,
      view: { authenticated: false, expiredReason: reason },
      credentials: null,
    };
  }
  let credentials = decryptCredentials(row);
  try {
    credentials = await ensureFreshAccessToken(row.id, sessionToken, credentials);
  } catch {
    await revokeBffSession(row.id);
    return { row: null, view: { authenticated: false, expiredReason: "idle" }, credentials: null };
  }
  const refreshedRow = (await findBffSessionByTokenHash(sha256(sessionToken))) ?? row;
  if (recordActivity) {
    await maybeRecordActivity(refreshedRow);
  }
  let me;
  try {
    me = await springMe(credentials.accessToken);
  } catch {
    await revokeBffSession(refreshedRow.id);
    return { row: null, view: { authenticated: false, expiredReason: "idle" }, credentials: null };
  }
  return {
    row: refreshedRow,
    credentials,
    view: {
      authenticated: true,
      user: {
        userId: me.userId,
        loginEmail: me.loginEmail,
        displayName: me.displayName,
        status: me.status,
      },
      absoluteExpiresAt: refreshedRow.absoluteExpiresAt.toISOString(),
      idleExpiresAt: refreshedRow.idleExpiresAt.toISOString(),
      sessionId: refreshedRow.id,
      passwordChangeRequired: credentials.passwordChangeRequired === true,
      passwordReminderDismissed: credentials.passwordReminderDismissed === true,
      onboarding: sessionOnboarding(me, credentials),
      realm: credentials.realm === "platform" ? "platform" : "tenant",
    },
  };
}

async function maybeRecordActivity(row: BffSessionRow): Promise<void> {
  const now = new Date();
  if (now.getTime() - row.lastActivityAt.getTime() < ACTIVITY_WRITE_THROTTLE_MS) {
    return;
  }
  await updateBffSessionActivity(row.id, idleExpiresAt(now), now);
}

async function ensureFreshAccessToken(
  sessionId: string,
  sessionToken: string,
  credentials: StoredCredentials,
): Promise<StoredCredentials> {
  if (!accessNeedsRefresh(credentials)) {
    return credentials;
  }
  const tokenHash = sha256(sessionToken);
  const lockUntil = new Date(Date.now() + REFRESH_LOCK_MS);
  const locked = await tryAcquireRefreshLock(sessionId, lockUntil);
  if (!locked) {
    await waitForPeerRefresh(tokenHash);
    const row = await findBffSessionByTokenHash(tokenHash);
    if (!row) {
      throw new SpringApiError(401);
    }
    return decryptCredentials(row);
  }
  try {
    const row = await findBffSessionByTokenHashForUpdate(tokenHash);
    if (!row || sessionIsExpired({ ...row, now: new Date() })) {
      throw new SpringApiError(401);
    }
    const current = decryptCredentials(row);
    if (!accessNeedsRefresh(current)) {
      return current;
    }
    const rotated = await springRefresh(current.refreshToken);
    const next: StoredCredentials = {
      accessToken: rotated.accessToken,
      accessExpiresAt: rotated.accessExpiresAt,
      refreshToken: rotated.refreshToken,
      passwordChangeRequired: current.passwordChangeRequired,
      passwordReminderDismissed: current.passwordReminderDismissed,
      passkeyPromptSkipped: current.passkeyPromptSkipped,
      realm: current.realm,
    };
    await updateBffSessionCredentials(
      row.id,
      encryptCredentials(next),
      getBffServerConfig().sessionEncryptionKeyId,
    );
    return next;
  } catch (err) {
    await revokeBffSession(sessionId);
    throw err;
  } finally {
    await releaseRefreshLock(sessionId);
  }
}

async function waitForPeerRefresh(tokenHash: Buffer): Promise<void> {
  for (let i = 0; i < 50; i += 1) {
    await new Promise((r) => setTimeout(r, 100));
    const row = await findBffSessionByTokenHash(tokenHash);
    if (row) {
      const creds = decryptCredentials(row);
      if (!accessNeedsRefresh(creds)) {
        return;
      }
    }
  }
}

export function verifyCsrf(row: BffSessionRow, csrfHeader: string | null): boolean {
  if (!csrfHeader) {
    return false;
  }
  const hash = sha256(csrfHeader);
  return hash.equals(row.csrfTokenHash);
}

export async function logoutSession(
  _sessionToken: string,
  credentials: StoredCredentials,
  row: BffSessionRow,
): Promise<void> {
  await clearAmbiguousWriteState(row.id);
  await revokeBffSession(row.id);
  try {
    await springLogout(credentials.accessToken, credentials.refreshToken);
  } catch {
    // Fail-closed browser session even if backend logout fails.
  }
}