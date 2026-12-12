import { springAccountCall } from "@/lib/server/bff-account";
import { jsonNoStore, organizationPath, requireBffFinancialAuth } from "@/lib/server/bff-financial";

const ISO_INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/;
const VIEWS = new Set(["active", "cleared", "all"]);

/**
 * The caller's notifications in the scoped organization (?org=), with the unread count (ADR-0005). Read on page load
 * and when the bell opens; nothing streams. `view` is active (the bell, default), cleared or all; `before` (ISO
 * instant) and `limit` (1–50) page back.
 */
export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const url = new URL(request.url);
  const params = new URLSearchParams();
  const before = url.searchParams.get("before");
  const limit = url.searchParams.get("limit");
  const view = url.searchParams.get("view");
  if (view !== null) {
    if (!VIEWS.has(view)) {
      return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
    }
    params.set("view", view);
  }
  if (before !== null) {
    if (!ISO_INSTANT.test(before)) {
      return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
    }
    params.set("before", before);
  }
  if (limit !== null) {
    const parsed = Number(limit);
    if (!Number.isInteger(parsed) || parsed < 1 || parsed > 50) {
      return jsonNoStore({ error: "Validation failed", code: "validation" }, 400);
    }
    params.set("limit", String(parsed));
  }
  const query = params.size ? `?${params.toString()}` : "";
  return springAccountCall(auth.accessToken, "GET", organizationPath(auth.scope, `/notifications${query}`));
}
