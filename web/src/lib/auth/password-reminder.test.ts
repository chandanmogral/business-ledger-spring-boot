import { describe, expect, it } from "vitest";
import {
  PASSWORD_REMINDER_STORAGE_KEY,
  clearPasswordReminderSkip,
  passwordReminderSkippedForSession,
  rememberPasswordReminderSkipped,
  shouldForcePasswordChange,
} from "./password-reminder";

describe("password reminder skip", () => {
  it("keeps the persistent requirement and dismisses only the current session", () => {
    expect(shouldForcePasswordChange({ passwordChangeRequired: true })).toBe(true);
    expect(
      shouldForcePasswordChange({ passwordChangeRequired: true, passwordReminderDismissed: true }),
    ).toBe(false);
    expect(shouldForcePasswordChange({ passwordChangeRequired: false, passwordReminderDismissed: true })).toBe(false);
    const storage = new Map<string, string>();
    const memory = {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => {
        storage.set(key, value);
      },
      removeItem: (key: string) => {
        storage.delete(key);
      },
    } as Storage;
    rememberPasswordReminderSkipped(memory, "session-a");
    expect(storage.get(PASSWORD_REMINDER_STORAGE_KEY)).toBe("session-a");
    expect(JSON.stringify([...storage.values()])).not.toContain("password");
    expect(passwordReminderSkippedForSession(memory, "session-a")).toBe(true);
    expect(passwordReminderSkippedForSession(memory, "session-b")).toBe(false);
    clearPasswordReminderSkip(memory);
    expect(passwordReminderSkippedForSession(memory, "session-a")).toBe(false);
  });
});
