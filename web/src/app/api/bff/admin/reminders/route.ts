import { requireBffAdminAuth, requireBffAdminWrite } from "@/lib/server/bff-admin";
import { jsonNoStore } from "@/lib/server/bff-financial";
import { reminderForbidden, springRemindersCall } from "@/lib/server/bff-reminders";
import { readJsonBody } from "@/lib/server/http/bff-route";
import { sanitizeReminderPayload } from "@/lib/reminders";

/** The scoped organization's reminders (?org=). Organization admins only. */
export async function GET(request: Request) {
  const auth = await requireBffAdminAuth(request);
  if (auth instanceof Response) {
    return auth;
  }
  return reminderForbidden(auth) ?? springRemindersCall(auth, "GET", "");
}

/** Schedules a reminder. Organization admins only. */
export async function POST(request: Request) {
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  const forbidden = reminderForbidden(auth);
  if (forbidden) {
    return forbidden;
  }
  let raw: unknown;
  try {
    raw = await readJsonBody(request);
  } catch {
    return jsonNoStore({ error: "Validation failed" }, 400);
  }
  const body = sanitizeReminderPayload(raw);
  if (!body) {
    return jsonNoStore({ error: "Validation failed" }, 400);
  }
  return springRemindersCall(auth, "POST", "", body);
}
