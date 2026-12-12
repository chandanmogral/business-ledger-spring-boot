import { requireBffAdminWrite } from "@/lib/server/bff-admin";
import { jsonNoStore } from "@/lib/server/bff-financial";
import { isUuid } from "@/lib/server/bff-approvals";
import { reminderForbidden, springRemindersCall } from "@/lib/server/bff-reminders";

type Params = { params: Promise<{ reminderId: string; action: string }> };

const ACTIONS = new Set(["pause", "resume"]);

/** Pauses or resumes a reminder. Organization admins only. */
export async function POST(request: Request, { params }: Params) {
  const { reminderId, action } = await params;
  if (!isUuid(reminderId) || !ACTIONS.has(action)) {
    return jsonNoStore({ error: "Not found" }, 404);
  }
  const auth = await requireBffAdminWrite(request);
  if (auth instanceof Response) {
    return auth;
  }
  return reminderForbidden(auth) ?? springRemindersCall(auth, "POST", `/${reminderId}/${action}`);
}
