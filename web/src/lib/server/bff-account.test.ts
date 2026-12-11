import { describe, expect, it } from "vitest";
import {
  sanitizeOrganizationConfigurationBody,
  sanitizePasskeyRenameBody,
  sanitizePasskeyRevokeBody,
  sanitizePreferencesBody,
  sanitizeProfileBody,
} from "./bff-account";

describe("account settings allowlists", () => {
  it("forwards own-profile fields and rejects sign-in identity or unknown fields", () => {
    const profile = { firstName: "Ada", lastName: "L", phonePrimary: "+91 98450 12345", city: null };
    expect(sanitizeProfileBody(profile)).toEqual(profile);
    expect(sanitizeProfileBody({ ...profile, loginEmail: "x@example.test" })).toBeNull();
    expect(sanitizeProfileBody({ ...profile, username: "admin" })).toBeNull();
    expect(sanitizeProfileBody({ ...profile, userId: "u-2" })).toBeNull();
    expect(sanitizeProfileBody({ ...profile, firstName: 5 })).toBeNull();
    expect(sanitizeProfileBody([profile])).toBeNull();
  });

  it("accepts only boolean reminder flags", () => {
    expect(sanitizePreferencesBody({ passkeyReminderMuted: false })).toEqual({ passkeyReminderMuted: false });
    expect(sanitizePreferencesBody({})).toBeNull();
    expect(sanitizePreferencesBody({ passkeyReminderMuted: "no" })).toBeNull();
    expect(sanitizePreferencesBody({ hasPasskey: true })).toBeNull();
  });

  it("accepts only organization timezone and approval settings", () => {
    expect(sanitizeOrganizationConfigurationBody({ ledgerLoggerEntryApprovalRequired: true })).toEqual({
      ledgerLoggerEntryApprovalRequired: true,
    });
    expect(sanitizeOrganizationConfigurationBody({ timezone: "Asia/Kolkata" })).toEqual({ timezone: "Asia/Kolkata" });
    expect(sanitizeOrganizationConfigurationBody({})).toBeNull();
    expect(sanitizeOrganizationConfigurationBody({ status: "SUSPENDED" })).toBeNull();
    expect(sanitizeOrganizationConfigurationBody({ ledgerLoggerEntryApprovalRequired: "true" })).toBeNull();
  });

  it("trims and bounds passkey labels and forwards only the removal proof", () => {
    expect(sanitizePasskeyRenameBody({ label: "  Laptop  " })).toEqual({ label: "Laptop" });
    expect(sanitizePasskeyRenameBody({ label: " " })).toBeNull();
    expect(sanitizePasskeyRenameBody({ label: "x".repeat(65) })).toBeNull();
    const proof = { challengeId: "c-1", assertion: { id: "a", response: {} } };
    expect(sanitizePasskeyRevokeBody(proof)).toEqual(proof);
    expect(sanitizePasskeyRevokeBody({ ...proof, userId: "u-2" })).toBeNull();
    expect(sanitizePasskeyRevokeBody({ challengeId: "c-1" })).toBeNull();
  });
});
