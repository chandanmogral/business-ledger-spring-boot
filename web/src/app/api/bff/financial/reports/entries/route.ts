import {
  appendBusinessScope,
  jsonNoStore,
  organizationPath,
  requireBffFinancialAuth,
  springFinancialGet,
} from "@/lib/server/bff-financial";
import { normalizeEntrySearch } from "@/lib/financial/normalize-spring";

export async function GET(request: Request) {
  const auth = await requireBffFinancialAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  const url = new URL(request.url);
  const forward = new URLSearchParams();
  for (const key of ["fromDate", "toDate", "ledgerId", "entryEvent", "q", "page", "size"]) {
    const value = url.searchParams.get(key);
    if (value) {
      forward.set(key, value);
    }
  }
  const merged = appendBusinessScope(forward, auth.scope.businessIds);
  const query = merged.size ? `?${merged.toString()}` : "";
  const payload = await springFinancialGet<Parameters<typeof normalizeEntrySearch>[0]>(
    auth.accessToken,
    organizationPath(auth.scope, `/reports/entries${query}`),
  );
  if (payload instanceof Response) {
    return payload;
  }
  return jsonNoStore(normalizeEntrySearch(payload));
}