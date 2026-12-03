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
      throw new SpringApiError(response.status);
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
  constructor(readonly status: number) {
    super("Authentication failed");
    this.name = "SpringApiError";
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