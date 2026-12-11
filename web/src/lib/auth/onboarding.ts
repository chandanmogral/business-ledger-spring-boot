/**
 * Which onboarding prompts to show after sign-in, in order:
 * 1. Change password (its own page) — while the initial password is still in use.
 * 2. Set up a passkey — while the account has none.
 * 3. Walkthrough — organization admins, once. Finishing or skipping it ends it for good.
 * Reminders: "Not now" hides one for the current sign-in; "Don't remind me again" hides it on later sign-ins too.
 */
export type OnboardingState = {
  tourCompleted: boolean;
  passwordReminderMuted: boolean;
  passkeyReminderMuted: boolean;
  hasPasskey: boolean;
  passkeyPromptSkipped: boolean;
};

export type OnboardingAction = "skipPasskey" | "mutePasskey" | "finishTour" | "mutePassword";

export const ONBOARDING_ACTIONS: readonly OnboardingAction[] = [
  "skipPasskey",
  "mutePasskey",
  "finishTour",
  "mutePassword",
];

export function isOnboardingAction(value: unknown): value is OnboardingAction {
  return typeof value === "string" && (ONBOARDING_ACTIONS as readonly string[]).includes(value);
}

export function showPasskeyPrompt(state: OnboardingState | undefined): boolean {
  if (!state) return false;
  return !state.hasPasskey && !state.passkeyReminderMuted && !state.passkeyPromptSkipped;
}

export function showWalkthrough(state: OnboardingState | undefined, isOrganizationAdmin: boolean): boolean {
  if (!state || !isOrganizationAdmin) return false;
  return !state.tourCompleted;
}
