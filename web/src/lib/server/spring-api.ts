import "server-only";
import { getBffServerConfig } from "./env";

const AUTH_TIMEOUT_MS = 15_000;

export type SpringTokenResponse = {
  accessToken: string;
  accessExpiresAt: string;
  refreshToken: string;
  refreshExpiresAt: string;
  refreshTokenFamilyId: string;
};

export type SpringMeResponse = {
  userId: string;
  loginEmail: string;
  displayName: string;
  status: string;
  organizations: Array<{
    organizationId: string;
    name: string;
    slug: string;
    role: string;
  }>;
  /** Missing on an older API; treat as nothing chosen yet. */
  onboarding?: SpringOnboarding;
};

export type SpringOnboarding = {
  tourCompleted: boolean;
  passwordReminderMuted: boolean;
  passkeyReminderMuted: boolean;
  hasPasskey: boolean;
};

async function springFetch<T>(
  path: string,
  init: RequestInit & { accessToken?: string; browserOrigin?: string },
): Promise<T> {
  const { springApiBaseUrl } = getBffServerConfig();
  const url = `${springApiBaseUrl}${path}`;
  const headers = new Headers(init.headers);
  headers.set("Accept", "application/json");
  if (init.accessToken) {
    headers.set("Authorization", `Bearer ${init.accessToken}`);
  }
  if (init.browserOrigin) {
    headers.set("Origin", init.browserOrigin);
  }
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), AUTH_TIMEOUT_MS);
  try {
    const response = await fetch(url, {
      ...init,
      headers,
      signal: controller.signal,
      cache: "no-store",
    });
    if (!response.ok) {
      throw new SpringApiError(response.status, ...(await readErrorCode(response)));
    }
    if (response.status === 204) {
      return undefined as T;
    }
    return (await response.json()) as T;
  } finally {
    clearTimeout(timeout);
  }
}

export class SpringApiError extends Error {
  /**
   * `code` and `detail` are set only when the API returned a stable machine-readable error code (for example
   * SLUG_TAKEN); `detail` is then the API's own safe message. Neither ever carries request values.
   */
  constructor(
    readonly status: number,
    readonly code?: string,
    readonly detail?: string,
  ) {
    super("Authentication failed");
    this.name = "SpringApiError";
  }
}

const ERROR_CODE = /^[A-Z][A-Z_]{1,63}$/;

async function readErrorCode(response: Response): Promise<[string?, string?]> {
  try {
    const body = (await response.json()) as { code?: unknown; message?: unknown };
    if (typeof body?.code !== "string" || !ERROR_CODE.test(body.code)) {
      return [];
    }
    const detail = typeof body.message === "string" ? body.message.slice(0, 200) : undefined;
    return [body.code, detail];
  } catch {
    return [];
  }
}

export function springPasskeyAuthenticateOptions(browserOrigin: string): Promise<{
  challengeId: string;
  publicKey: Record<string, unknown>;
}> {
  return springFetch("/api/v1/auth/passkey/authenticate/options", {
    method: "POST",
    browserOrigin,
  });
}

export function springPasswordLogin(
  browserOrigin: string,
  body: { username: string; organizationSlug: string; password: string },
): Promise<SpringTokenResponse & { passwordChangeRequired?: boolean; realm?: string }> {
  return springFetch("/api/v1/auth/password/login", {
    method: "POST",
    browserOrigin,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springPlatformOrganizations(accessToken: string): Promise<unknown> {
  return springFetch("/api/v1/platform/organizations", { method: "GET", accessToken });
}

export function springPlatformCreateOrganization(accessToken: string, body: unknown): Promise<unknown> {
  return springFetch("/api/v1/platform/organizations", {
    method: "POST",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springPlatformOrganization(accessToken: string, organizationId: string): Promise<unknown> {
  return springFetch(`/api/v1/platform/organizations/${organizationId}`, { method: "GET", accessToken });
}

export function springPlatformUpdateOrganizationDetails(
  accessToken: string,
  organizationId: string,
  body: unknown,
): Promise<unknown> {
  return springFetch(`/api/v1/platform/organizations/${organizationId}`, {
    method: "PUT",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springPlatformUpdateOrganization(accessToken: string, organizationId: string, body: unknown): Promise<unknown> {
  return springFetch(`/api/v1/platform/organizations/${organizationId}`, {
    method: "PATCH",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springPlatformPermanentlyBlockOrganization(
  accessToken: string,
  organizationId: string,
  body: unknown,
): Promise<unknown> {
  return springFetch(`/api/v1/platform/organizations/${organizationId}/permanent-block`, {
    method: "POST",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springPasswordChange(
  accessToken: string,
  body: { currentPassword?: string; newPassword: string; passkeyChallengeId?: string; passkeyAssertion?: unknown },
): Promise<SpringTokenResponse> {
  return springFetch("/api/v1/auth/password/change", {
    method: "POST",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springPasskeyAuthenticateVerify(
  browserOrigin: string,
  body: { challengeId: string; assertion: unknown },
): Promise<SpringTokenResponse> {
  return springFetch("/api/v1/auth/passkey/authenticate/verify", {
    method: "POST",
    browserOrigin,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export function springRefresh(refreshToken: string): Promise<SpringTokenResponse> {
  return springFetch<SpringTokenResponse>("/api/v1/auth/token/refresh", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ refreshToken }),
  });
}

export function springLogout(accessToken: string, refreshToken: string): Promise<SpringTokenResponse> {
  return springFetch<SpringTokenResponse>("/api/v1/auth/logout", {
    method: "POST",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ refreshToken }),
  });
}

export function springMe(accessToken: string): Promise<SpringMeResponse> {
  return springFetch<SpringMeResponse>("/api/v1/me", {
    method: "GET",
    accessToken,
  });
}

export function springUpdateOnboarding(
  accessToken: string,
  body: { tourCompleted?: boolean; passwordReminderMuted?: boolean; passkeyReminderMuted?: boolean },
): Promise<SpringOnboarding> {
  return springFetch<SpringOnboarding>("/api/v1/me/onboarding", {
    method: "POST",
    accessToken,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** Starts adding a passkey to the signed-in account. */
export function springPasskeyRegisterOptions(
  accessToken: string,
  browserOrigin: string,
  label?: string,
): Promise<{ challengeId: string; publicKey: Record<string, unknown> }> {
  return springFetch("/api/v1/auth/passkey/register/options", {
    method: "POST",
    accessToken,
    browserOrigin,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(label ? { label } : {}),
  });
}

export function springPasskeyRegisterVerify(
  accessToken: string,
  browserOrigin: string,
  body: { challengeId: string; attestation: unknown },
): Promise<{ status: string }> {
  return springFetch("/api/v1/auth/passkey/register/verify", {
    method: "POST",
    accessToken,
    browserOrigin,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
}

export type SpringAccessContextResponse = {
  userId: string;
  organizations: Array<{
    organizationId: string;
    name: string;
    slug: string;
    orgRole: string;
    /** Org-wide presentation capabilities (ORG_ADMIN only). */
    organizationCapabilities?: string[];
    /** Deprecated union field; prefer organizationCapabilities and per-business capabilities. */
    capabilities: string[];
    businesses: Array<{
      businessId: string;
      name: string;
      status: string;
      businessRole: string | null;
      capabilities?: string[];
    }>;
  }>;
};

export function springAccessContext(accessToken: string): Promise<SpringAccessContextResponse> {
  return springFetch<SpringAccessContextResponse>("/api/v1/access-context", {
    method: "GET",
    accessToken,
  });
}

export function springInvitationOnboardOptions(
  browserOrigin: string,
  invitationToken: string,
  label?: string,
): Promise<{ challengeId: string; publicKey: Record<string, unknown> }> {
  return springFetch("/api/v1/auth/invitation/onboard/register/options", {
    method: "POST",
    browserOrigin,
    headers: {
      "Content-Type": "application/json",
      "X-Invitation-Token": invitationToken,
    },
    body: JSON.stringify(label ? { label } : {}),
  });
}

export function springInvitationOnboardVerify(
  browserOrigin: string,
  invitationToken: string,
  body: { challengeId: string; attestation: unknown },
): Promise<SpringTokenResponse> {
  return springFetch<SpringTokenResponse>("/api/v1/auth/invitation/onboard/register/verify", {
    method: "POST",
    browserOrigin,
    headers: {
      "Content-Type": "application/json",
      "X-Invitation-Token": invitationToken,
    },
    body: JSON.stringify(body),
  });
}