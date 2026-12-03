/** HTTP loopback browser origins allowed with WEB_BFF_LOCAL_LOOPBACK. */
const LOOPBACK_HTTP_ORIGIN =
  /^http:\/\/(localhost|127\.0\.0\.1|\[::1\])(?::[1-9]\d{0,4})?$/i;

export function isHttpLoopbackOrigin(origin: string): boolean {
  return LOOPBACK_HTTP_ORIGIN.test(origin);
}

export function assertLocalLoopbackOriginsOnly(origins: string[]): void {
  if (origins.length === 0) {
    throw new Error("WEB_ALLOWED_ORIGINS must list exact origins without wildcards");
  }
  for (const origin of origins) {
    if (origin.includes("*")) {
      throw new Error("WEB_BFF_LOCAL_LOOPBACK cannot be used with wildcard origins");
    }
    if (origin.startsWith("https://")) {
      throw new Error("WEB_BFF_LOCAL_LOOPBACK does not allow HTTPS origins");
    }
    if (!isHttpLoopbackOrigin(origin)) {
      throw new Error(
        "WEB_BFF_LOCAL_LOOPBACK requires each WEB_ALLOWED_ORIGINS entry to be HTTP loopback only",
      );
    }
  }
}