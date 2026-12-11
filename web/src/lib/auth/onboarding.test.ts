import { describe, expect, it } from "vitest";
import { isOnboardingAction, showPasskeyPrompt, showWalkthrough, type OnboardingState } from "./onboarding";
import { shouldForcePasswordChange } from "./password-reminder";

const fresh: OnboardingState = {
  tourCompleted: false,
  passwordReminderMuted: false,
  passkeyReminderMuted: false,
  hasPasskey: false,
  passkeyPromptSkipped: false,
};

describe("onboarding prompts", () => {
  it("prompts a new account for a passkey until it has one, skips it, or mutes it", () => {
    expect(showPasskeyPrompt(fresh)).toBe(true);
    expect(showPasskeyPrompt({ ...fresh, hasPasskey: true })).toBe(false);
    expect(showPasskeyPrompt({ ...fresh, passkeyPromptSkipped: true })).toBe(false);
    expect(showPasskeyPrompt({ ...fresh, passkeyReminderMuted: true })).toBe(false);
    expect(showPasskeyPrompt(undefined)).toBe(false);
  });

  it("walks organization admins through once", () => {
    expect(showWalkthrough(fresh, true)).toBe(true);
    expect(showWalkthrough(fresh, false)).toBe(false);
    expect(showWalkthrough({ ...fresh, tourCompleted: true }, true)).toBe(false);
  });

  it("stops forcing the password page when the reminder is muted", () => {
    expect(shouldForcePasswordChange({ passwordChangeRequired: true })).toBe(true);
    expect(shouldForcePasswordChange({ passwordChangeRequired: true, onboarding: { ...fresh, passwordReminderMuted: true } })).toBe(false);
  });

  it("accepts only known actions", () => {
    expect(isOnboardingAction("mutePasskey")).toBe(true);
    expect(isOnboardingAction("deleteAccount")).toBe(false);
    expect(isOnboardingAction(undefined)).toBe(false);
  });
});
