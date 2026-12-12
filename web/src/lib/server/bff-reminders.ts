import "server-only";
import { NextResponse } from "next/server";
import type { BffAdminAuth } from "./bff-admin";
import { hasOrgAdminCapabilities } from "./bff-admin";
import { NO_STORE_HEADERS, organizationPath } from "./bff-financial";
import { springApprovalsCall } from "./bff-approvals";

/** Spring reminder error codes whose message the UI may show (ReminderException). */
const REMINDER_SAFE_CODES: ReadonlySet<string> = new Set(["VALIDATION_FAILED", "NOT_FOUND", "REMINDER_COMPLETED"]);

/** 403 unless the caller is an organization admin in the scoped organization. */
export function reminderForbidden(auth: BffAdminAuth): NextResponse | null {
  return hasOrgAdminCapabilities(auth.effectiveCapabilities)
    ? null
    : NextResponse.json({ error: "Forbidden" }, { status: 403, headers: NO_STORE_HEADERS });
}

/** Calls {@code /api/v1/organizations/{org}/reminders{suffix}} in Spring. */
export function springRemindersCall(
  auth: BffAdminAuth,
  method: "GET" | "POST" | "DELETE",
  suffix: string,
  body?: unknown,
): Promise<NextResponse> {
  return springApprovalsCall(auth.accessToken, method, organizationPath(auth.scope, `/reminders${suffix}`), body, REMINDER_SAFE_CODES);
}
