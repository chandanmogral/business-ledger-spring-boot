import { describe, expect, it } from "vitest";
import { notificationHref, relativeTime } from "./notifications-client";

describe("notificationHref", () => {
  const org = "11111111-1111-1111-1111-111111111111";

  it("keeps the organization scope and existing query", () => {
    expect(notificationHref("/approvals?tab=history", org)).toBe(`/approvals?tab=history&org=${org}`);
    expect(notificationHref("/admin", org)).toBe(`/admin?org=${org}`);
  });

  it("refuses anything that is not an in-app path", () => {
    expect(notificationHref(null, org)).toBeNull();
    expect(notificationHref("https://example.com", org)).toBeNull();
    expect(notificationHref("//example.com/x", org)).toBeNull();
  });
});

describe("relativeTime", () => {
  const now = new Date("2026-12-12T10:00:00Z");

  it("says how long ago", () => {
    expect(relativeTime("2026-12-12T09:59:30Z", now)).toBe("just now");
    expect(relativeTime("2026-12-12T09:55:00Z", now)).toBe("5 min ago");
    expect(relativeTime("2026-12-12T07:00:00Z", now)).toBe("3 h ago");
    expect(relativeTime("2026-12-10T10:00:00Z", now)).toBe("2 d ago");
  });
});
