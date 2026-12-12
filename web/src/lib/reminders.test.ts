import { describe, expect, it } from "vitest";
import {
  buildReminderPayload,
  describeRepeat,
  emptyReminderForm,
  sanitizeReminderPayload,
  validateReminder,
} from "./reminders";

describe("reminders", () => {
  it("describes how often a reminder repeats", () => {
    expect(describeRepeat("ONCE", 3)).toBe("Once");
    expect(describeRepeat("YEARLY", 1)).toBe("Every year");
    expect(describeRepeat("WEEKLY", 2)).toBe("Every 2 weeks");
  });

  it("validates the add form", () => {
    const form = { ...emptyReminderForm("2026-12-12"), title: " ", interval: "0", endDate: "2026-12-01" };
    expect(validateReminder(form)).toEqual({
      title: "Enter a title.",
      interval: "Enter a whole number from 1 to 365.",
      endDate: "The end date cannot be before the start date.",
    });
    expect(validateReminder({ ...form, frequency: "ONCE", title: "Test" })).toEqual({});
  });

  it("builds a payload that the BFF accepts", () => {
    const payload = buildReminderPayload({
      ...emptyReminderForm("2026-12-12"),
      title: " Emission test ",
      frequency: "ONCE",
      interval: "4",
      endDate: "2027-01-01",
    });
    expect(payload).toEqual({
      title: "Emission test",
      notes: null,
      frequency: "ONCE",
      interval: 1,
      startDate: "2026-12-12",
      time: "09:00",
      endDate: null,
    });
    expect(sanitizeReminderPayload(payload)).toEqual(payload);
  });

  it("refuses unknown fields and malformed values", () => {
    const good = buildReminderPayload({ ...emptyReminderForm("2026-12-12"), title: "Review payments", frequency: "DAILY" });
    expect(sanitizeReminderPayload({ ...good, extra: 1 })).toBeNull();
    expect(sanitizeReminderPayload({ ...good, frequency: "HOURLY" })).toBeNull();
    expect(sanitizeReminderPayload({ ...good, time: "25:00" })).toBeNull();
    expect(sanitizeReminderPayload({ ...good, startDate: "2026-02-30" })).toBeNull();
  });
});
