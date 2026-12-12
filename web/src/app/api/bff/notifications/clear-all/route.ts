import { springAccountCall } from "@/lib/server/bff-account";
import { organizationPath } from "@/lib/server/bff-financial";
import { requireBffFinancialWrite } from "@/lib/server/bff-financial-write";

/** Clears all of the caller's notifications from the bell in the scoped organization. CSRF-protected. */
export async function POST(request: Request) {
  const auth = await requireBffFinancialWrite(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  return springAccountCall(auth.accessToken, "POST", organizationPath(auth.scope, "/notifications/clear-all"));
}
