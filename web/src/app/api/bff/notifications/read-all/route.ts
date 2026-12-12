import { springAccountCall } from "@/lib/server/bff-account";
import { organizationPath } from "@/lib/server/bff-financial";
import { requireBffFinancialWrite } from "@/lib/server/bff-financial-write";

/** Marks all of the caller's notifications in the scoped organization read. CSRF-protected. */
export async function POST(request: Request) {
  const auth = await requireBffFinancialWrite(request, false);
  if (auth instanceof Response) {
    return auth;
  }
  return springAccountCall(auth.accessToken, "POST", organizationPath(auth.scope, "/notifications/read-all"));
}
