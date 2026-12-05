import { readWriteJsonBody } from "@/lib/server/bff-financial-write";
import { jsonNoStore, organizationPath, requireBffAdminWrite, springAdminJson } from "@/lib/server/bff-admin";

type Params = { params: Promise<{ businessId: string; userId: string }> };

export async function PATCH(request: Request, { params }: Params) {
  const { businessId, userId } = await params;
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const body = await readWriteJsonBody(request);
  if (body instanceof Response) {
    return body;
  }
  const updated = await springAdminJson(
    auth.accessToken,
    "PATCH",
    organizationPath(auth.scope, `/businesses/${businessId}/assignments/${userId}`),
    body,
  );
  if (updated instanceof Response) {
    return updated;
  }
  return jsonNoStore(updated);
}