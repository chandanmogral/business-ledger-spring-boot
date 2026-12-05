import { jsonNoStore, organizationPath, requireBffAdminAuth, springAdminGet } from "@/lib/server/bff-admin";

export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const rows = await springAdminGet<Array<{ businessId: string; name: string; status: string }>>(
    auth.accessToken,
    organizationPath(auth.scope, "/businesses/managed"),
  );
  if (rows instanceof Response) {
    return rows;
  }
  return jsonNoStore(rows);
}