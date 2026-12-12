import { organizationPath, requireBffFinancialAuth } from "@/lib/server/bff-financial";
import { springApprovalsCall } from "@/lib/server/bff-approvals";
import { filterSubmissionsToScope } from "@/lib/approvals/scope";

/** Entries waiting for approval that the caller may see, limited to the businesses selected in the shell. */
export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const response = await springApprovalsCall(auth.accessToken, "GET", organizationPath(auth.scope, "/approvals/pending"));
  return filterSubmissionsToScope(response, auth.scope.businessIds);
}

