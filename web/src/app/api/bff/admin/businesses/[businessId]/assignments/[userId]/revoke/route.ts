import { readWriteJsonBody } from "@/lib/server/bff-financial-write";
import { jsonNoStore, organizationPath, requireBffAdminWrite, springAdminJson } from "@/lib/server/bff-admin";

type Params = { params: Promise<{ businessId: string; userId: string }> };

export async function POST(request: Request, { params }: Params) {
  const { businessId, userId } = await params;
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const result = await springAdminJson(
    auth.accessToken,
    "POST",
    organizationPath(auth.scope, `/businesses/${businessId}/assignments/${userId}/revoke`),
    body ?? {},
  );
  if (result instanceof Response) {
    return result;
  }
  return jsonNoStore(result);
}