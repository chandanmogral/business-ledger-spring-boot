import { jsonNoStore, organizationPath, requireBffAdminAuth, springAdminGet } from "@/lib/server/bff-admin";

export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const rows = await springAdminGet(auth.accessToken, organizationPath(auth.scope, "/business-assignments"));
  if (rows instanceof Response) {
    return rows;
  }
  return jsonNoStore(rows);
}