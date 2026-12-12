import { NextResponse } from "next/server";
import { NO_STORE_HEADERS } from "@/lib/server/bff-financial";

/**
 * Narrows a successful `{ submissions: [...] }` response to the businesses selected in the shell. An empty selection
 * means every business the caller can see; error responses pass through unchanged.
 */
export async function filterSubmissionsToScope(response: NextResponse, businessIds: string[]): Promise<NextResponse> {
  if (!response.ok || businessIds.length === 0) {
    return response;
  }
  const body = (await response.json()) as { submissions?: Array<{ businessId: string }> } & Record<string, unknown>;
  const allowed = new Set(businessIds);
  const submissions = (body.submissions ?? []).filter((row) => allowed.has(row.businessId));
  return NextResponse.json({ ...body, submissions }, { status: response.status, headers: NO_STORE_HEADERS });
}
