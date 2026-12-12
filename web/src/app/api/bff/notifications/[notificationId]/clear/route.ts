import { springAccountCall, UUID_PATTERN } from "@/lib/server/bff-account";
import { jsonNoStore, organizationPath } from "@/lib/server/bff-financial";
import { requireBffFinancialWrite } from "@/lib/server/bff-financial-write";

type Params = { params: Promise<{ notificationId: string }> };

/** Clears one of the caller's notifications from the bell. CSRF-protected; Spring ignores ids that are not theirs. */
export async function POST(request: Request, { params }: Params) {
  const { notificationId } = await params;
  if (!UUID_PATTERN.test(notificationId)) {
    return jsonNoStore({ error: "Not found" }, 404);
  }
  const auth = await requireBffFinancialWrite(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  return springAccountCall(auth.accessToken, "POST", organizationPath(auth.scope, `/notifications/${notificationId}/clear`));
}
