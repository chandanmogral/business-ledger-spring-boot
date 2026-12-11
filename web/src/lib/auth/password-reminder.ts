export const PASSWORD_REMINDER_STORAGE_KEY = "bl.passwordReminder.dismissedSessionId";

export function shouldForcePasswordChange(view: {
  passwordChangeRequired?: boolean;
  passwordReminderDismissed?: boolean;
  onboarding?: { passwordReminderMuted?: boolean };
}): boolean {
  return (
    view.passwordChangeRequired === true &&
    view.passwordReminderDismissed !== true &&
    view.onboarding?.passwordReminderMuted !== true
  );
}

export function rememberPasswordReminderSkipped(storage: Storage, sessionId: string): void {
  storage.setItem(PASSWORD_REMINDER_STORAGE_KEY, sessionId);
}

export function passwordReminderSkippedForSession(storage: Storage, sessionId: string): boolean {
  return storage.getItem(PASSWORD_REMINDER_STORAGE_KEY) === sessionId;
}

export function clearPasswordReminderSkip(storage: Storage): void {
  storage.removeItem(PASSWORD_REMINDER_STORAGE_KEY);
}
