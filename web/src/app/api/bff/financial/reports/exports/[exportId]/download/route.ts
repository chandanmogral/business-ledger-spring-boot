import { NextResponse } from "next/server";
import { getBffServerConfig } from "@/lib/server/env";
import { NO_STORE_HEADERS, organizationPath, requireBffFinancialAuth } from "@/lib/server/bff-financial";
import { exportIdOrReject, safeAttachmentDisposition } from "@/lib/server/bff-report-export";

type Params = { params: Promise<{ exportId: string }> };

export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { exportId } = await params;
  const rejected = exportIdOrReject(exportId);
  if (rejected) {
    return rejected;
  }
  const { springApiBaseUrl } = getBffServerConfig();
  const upstream = await fetch(
    `${springApiBaseUrl}${organizationPath(auth.scope, `/reports/exports/${exportId}/download`)}`,
    {
      method: "GET",
      headers: {
        Accept: "text/csv, application/octet-stream",
        Authorization: `Bearer ${auth.accessToken}`,
      },
      cache: "no-store",
    },
  );
  if (upstream.status === 401) {
    return NextResponse.json({ error: "Unauthenticated" }, { status: 401, headers: NO_STORE_HEADERS });
  }
  if (upstream.status === 403) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
  }
  if (upstream.status === 400) {
    return NextResponse.json({ error: "Export is not available" }, { status: 400, headers: NO_STORE_HEADERS });
  }
  if (!upstream.ok || !upstream.body) {
    return NextResponse.json({ error: "Upstream error" }, { status: 502, headers: NO_STORE_HEADERS });
  }
  const headers = new Headers();
  headers.set("Cache-Control", "no-store");
  headers.set("Content-Type", upstream.headers.get("content-type") ?? "text/csv; charset=utf-8");
  headers.set("Content-Disposition", safeAttachmentDisposition(upstream.headers.get("content-disposition"), exportId));
  headers.set("X-Content-Type-Options", "nosniff");
  return new Response(upstream.body, { status: 200, headers });
}
