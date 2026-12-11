import { NextResponse } from "next/server";
import {
  businessInCallerScope,
  jsonNoStore,
  organizationPath,
  requireBffAdminWrite,
  springAdminJson,
} from "@/lib/server/bff-admin";
import { readJsonBody } from "@/lib/server/http/bff-route";

type Params = { params: Promise<{ userId: string; businessId: string }> };

const NO_STORE = { "Cache-Control": "no-store" };

/** Sets a member's ledger access for one business: `{ allLedgers: true }` or an exact `{ ledgerIds }` set. */
export async function PUT(request: Request, { params }: Params) {
  const { userId, businessId } = await params;
  const auth = await requireBffAdminWrite(request, { idempotencyKey: true });
  if (auth instanceof Response) {
    return auth;
  }
  if (!businessInCallerScope(auth, businessId)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE });
  }
  let raw: Record<string, unknown>;
  try {
    raw = (await readJsonBody(request)) as Record<string, unknown>;
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  const keys = Object.keys(raw ?? {});
  const allLedgers = raw?.allLedgers === true;
  const ledgerIds = raw?.ledgerIds;
  const validShape =
    keys.every((key) => key === "allLedgers" || key === "ledgerIds") &&
    (allLedgers
      ? ledgerIds === undefined
      : Array.isArray(ledgerIds) && ledgerIds.length > 0 && ledgerIds.every((id) => typeof id === "string"));
  if (!validShape) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  const updated = await springAdminJson(
    auth.accessToken,
    "PUT",
    organizationPath(
      auth.scope,
      `/users/${encodeURIComponent(userId)}/assignments/${encodeURIComponent(businessId)}/ledgers`,
    ),
    allLedgers ? { allLedgers: true } : { ledgerIds },
    request.headers.get("idempotency-key")?.trim(),
  );
  if (updated instanceof Response) {
    return updated;
  }
  return jsonNoStore(updated);
}
