import { NextResponse } from "next/server";
import { isOnboardingAction } from "@/lib/auth/onboarding";
import { requireSignedInWrite } from "@/lib/server/bff-signed-in";
import { updateSessionFlags } from "@/lib/server/bff-session-service";
import { readJsonBody } from "@/lib/server/http/bff-route";
import { springUpdateOnboarding } from "@/lib/server/spring-api";

const NO_STORE = { "Cache-Control": "no-store" };

/**
 * Records an onboarding choice. "Not now" lives in this sign-in's session only; "don't remind me again"
 * and finishing the walkthrough are saved on the account so later sign-ins respect them.
 */
export async function POST(request: Request) {
  const auth = await requireSignedInWrite(request);
  if (auth instanceof NextResponse) {
    return auth;
  }
  let body: { action?: unknown };
  try {
    body = (await readJsonBody(request)) as { action?: unknown };
  } catch {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  const action = body?.action;
  if (!isOnboardingAction(action)) {
    return NextResponse.json({ error: "Validation failed" }, { status: 400, headers: NO_STORE });
  }
  try {
    if (action === "mutePasskey") {
      await springUpdateOnboarding(auth.credentials.accessToken, { passkeyReminderMuted: true });
    } else if (action === "mutePassword") {
      await springUpdateOnboarding(auth.credentials.accessToken, { passwordReminderMuted: true });
    } else if (action === "finishTour") {
      await springUpdateOnboarding(auth.credentials.accessToken, { tourCompleted: true });
    }
  } catch {
    return NextResponse.json({ error: "Could not save" }, { status: 502, headers: NO_STORE });
  }
  if (action === "skipPasskey" || action === "mutePasskey") {
    await updateSessionFlags(auth.sessionId, auth.credentials, { passkeyPromptSkipped: true });
  } else if (action === "mutePassword") {
    await updateSessionFlags(auth.sessionId, auth.credentials, { passwordReminderDismissed: true });
  }
  return NextResponse.json({ ok: true }, { headers: NO_STORE });
}
