import { jsonNoStore, organizationPath, requireBffFinancialAuth, springFinancialGet } from "@/lib/server/bff-financial";
import { exportIdOrReject } from "@/lib/server/bff-report-export";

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
  const job = await springFinancialGet(
    auth.accessToken,
    organizationPath(auth.scope, `/reports/exports/${exportId}`),
  );
  if (job instanceof Response) {
    return job;
  }
  return jsonNoStore(job);
}
