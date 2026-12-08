import { jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import {
  authorizeExportCreate,
  readExportCreateBody,
  requireBffExportWrite,
  springExportPost,
} from "@/lib/server/bff-report-export";
import type { ExportCreateBody } from "@/lib/reports/export-contract";

export async function POST(request: Request) {
  const auth = await requireBffExportWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  let payload: unknown;
  try {
    payload = await request.json();
  } catch {
    payload = null;
  }
  const body = readExportCreateBody(payload);
  if (body instanceof Response) {
    return body;
  }
  const denied = await authorizeExportCreate(auth, body as ExportCreateBody);
  if (denied) {
    return denied;
  }
  const created = await springExportPost(
    auth.accessToken,
    organizationPath(auth.scope, "/reports/exports"),
    body,
    auth.idempotencyKey,
  );
  if (created instanceof Response) {
    return created;
  }
  return jsonNoStore(created);
}
