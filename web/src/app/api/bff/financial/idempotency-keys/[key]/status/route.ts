import { jsonNoStore, organizationPath, requireBffFinancialAuth, springFinancialGet } from "@/lib/server/bff-financial";

type Params = { params: Promise<{ key: string }> };

export async function GET(request: Request, { params }: Params) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const { key } = await params;
  if (!key || key.length < 8 || key.length > 200) {
    return jsonNoStore({ error: "Validation failed" }, 400);
  }
  const status = await springFinancialGet<{
    status: string;
    operation: string | null;
    entryId: string | null;
    ledgerId: string | null;
    transferId: string | null;
    submissionId?: string | null;
  }>(auth.accessToken, organizationPath(auth.scope, `/ledger-writes/idempotency-keys/${encodeURIComponent(key)}`));
  if (status instanceof Response) {
    return status;
  }
  return jsonNoStore(status);
}