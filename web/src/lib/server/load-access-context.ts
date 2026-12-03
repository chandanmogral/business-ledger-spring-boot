import "server-only";
import { resolveSessionView } from "./bff-session-service";
import { springAccessContext } from "./spring-api";
import { normalizeAccessContext, type SafeAccessContext } from "./access-context";

export async function loadAccessContextForSession(
  sessionToken: string,
): Promise<SafeAccessContext | null> {
  const { view, credentials } = await resolveSessionView(sessionToken, false);
  if (!view.authenticated || !credentials) {
    return null;
  }
  try {
    const raw = await springAccessContext(credentials.accessToken);
    return normalizeAccessContext(raw);
  } catch {
    return null;
  }
}