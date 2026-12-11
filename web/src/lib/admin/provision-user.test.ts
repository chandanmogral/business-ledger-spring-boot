import { describe, expect, it } from "vitest";
import {
  loadProvisionAttempt,
  omitSecretFields,
  parseProvisionUser,
  provisionBodyOmitsConfirmation,
  saveProvisionAttempt,
  usersCreateVisible,
  usersTabVisible,
} from "./provision-user";

const valid = {
  firstName: "Ada",
  lastName: "Lovelace",
  phonePrimary: "9876543210",
  email: "Ada@Example.com",
  addressLine1: "1 Market",
  city: "Bengaluru",
  stateRegion: "KA",
  postalCode: "560001",
  username: "Ada.User",
  password: "initial-password-1",
  confirmPassword: "initial-password-1",
  assignments: [
    { businessId: "11111111-1111-4111-8111-111111111111", role: "LEDGER_LOGGER" as const, allLedgers: false, ledgerIds: ["22222222-2222-4222-8222-222222222222"] },
    { businessId: "33333333-3333-4333-8333-333333333333", role: "LEDGER_VIEWER" as const, allLedgers: false, ledgerIds: ["44444444-4444-4444-8444-444444444444"] },
  ],
};

describe("provision user form", () => {
  it("groups ledgers under businesses and omits the confirmation", () => {
    const parsed = parseProvisionUser(valid);
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;
    expect(provisionBodyOmitsConfirmation(parsed.body)).toBe(true);
    expect(parsed.body.username).toBe("ada.user");
    expect(parsed.body.assignments).toEqual([
      { businessId: valid.assignments[0].businessId, role: "LEDGER_LOGGER", ledgerIds: ["22222222-2222-4222-8222-222222222222"] },
      { businessId: valid.assignments[1].businessId, role: "LEDGER_VIEWER", ledgerIds: ["44444444-4444-4444-8444-444444444444"] },
    ]);
  });

  it("shows the users tab to administrators and create only to organization admins", () => {
    expect(usersTabVisible(["admin.organization"])).toBe(true);
    expect(usersTabVisible(["admin.business"])).toBe(true);
    expect(usersTabVisible(["nav.ledgers"])).toBe(false);
    expect(usersCreateVisible(["admin.business"])).toBe(false);
    expect(usersCreateVisible(["admin.organization"])).toBe(true);
  });

  it("stores a retry without the password and rejects storing one", () => {
    const storage = new Map<string, string>();
    const memory = {
      getItem: (key: string) => storage.get(key) ?? null,
      setItem: (key: string, value: string) => void storage.set(key, value),
      removeItem: (key: string) => void storage.delete(key),
    } as Storage;
    const parsed = parseProvisionUser(valid);
    if (!parsed.ok) throw new Error("expected valid");
    saveProvisionAttempt(memory, "sess-1", "org-1", "provision-key-12345678", omitSecretFields(parsed.body));
    expect(JSON.stringify([...storage.values()])).not.toContain("initial-password-1");
    expect(loadProvisionAttempt(memory, "sess-1", "org-1")?.idempotencyKey).toBe("provision-key-12345678");
    expect(loadProvisionAttempt(memory, "sess-2", "org-1")).toBeNull();
    expect(() => saveProvisionAttempt(memory, "sess-1", "org-1", "provision-key-12345678", parsed.body)).toThrow(/password/);
  });

  it("rejects a mismatch, a missing ledger, and an empty business list", () => {
    expect(parseProvisionUser({ ...valid, confirmPassword: "other-password-1" }).ok).toBe(false);
    expect(parseProvisionUser({ ...valid, assignments: [{ ...valid.assignments[0], ledgerIds: [] }] }).ok).toBe(false);
    expect(parseProvisionUser({ ...valid, assignments: [] }).ok).toBe(false);
  });
});

describe("provision user access choices", () => {
  it("sends no ledger list for All ledgers and for business admins", () => {
    const parsed = parseProvisionUser({
      ...valid,
      assignments: [
        { businessId: valid.assignments[0].businessId, role: "LEDGER_VIEWER", allLedgers: true, ledgerIds: ["ignored"] },
        { businessId: valid.assignments[1].businessId, role: "BUSINESS_ADMIN", allLedgers: false, ledgerIds: ["ignored"] },
      ],
    });
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;
    expect(parsed.body.assignments).toEqual([
      { businessId: valid.assignments[0].businessId, role: "LEDGER_VIEWER", ledgerIds: [] },
      { businessId: valid.assignments[1].businessId, role: "BUSINESS_ADMIN", ledgerIds: [] },
    ]);
  });
});
