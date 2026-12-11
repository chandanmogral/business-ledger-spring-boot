import { describe, expect, it } from "vitest";
import {
  buildCreatePayload,
  buildUpdatePayload,
  describePlatformError,
  emptyRegistrationForm,
  formatMinor,
  formFromDetail,
  majorToMinor,
  minorToMajor,
  suggestSlug,
  validateRegistration,
  type PlatformOrganizationDetail,
  type RegistrationForm,
} from "./platform-organizations";

function validForm(overrides: Partial<RegistrationForm> = {}): RegistrationForm {
  return {
    ...emptyRegistrationForm(),
    name: "North Traders",
    slug: "north-traders",
    addressLine1: "12 MG Road",
    city: "Bengaluru",
    stateRegion: "Karnataka",
    postalCode: "560001",
    country: "India",
    billDate: "2026-12-01",
    billingEmail: "billing@example.com",
    paidThroughDate: "2027-11-30",
    billingAmount: "12,500.50",
    pendingAmount: "0",
    currency: "INR",
    managerName: "Meera Rao",
    adminFirstName: "Asha",
    adminLastName: "Iyer",
    adminPhone: "+91 98450 12345",
    adminEmail: "asha@example.com",
    adminUsername: "asha",
    adminPassword: "first-admin-secret-1",
    adminPasswordConfirm: "first-admin-secret-1",
    ...overrides,
  };
}

describe("majorToMinor", () => {
  it("converts exactly without floating point", () => {
    expect(majorToMinor("0.1")).toBe(BigInt(10));
    expect(majorToMinor("12,500.5")).toBe(BigInt(1250050));
    expect(majorToMinor("1000000000000")).toBe(BigInt("100000000000000"));
  });

  it("rejects negatives, extra decimals, junk and overflow", () => {
    for (const bad of ["-1", "1.005", "abc", "", "1e3", "1000000000000.01"]) {
      expect(majorToMinor(bad)).toBeNull();
    }
  });

  it("formats minor units with currency", () => {
    expect(formatMinor(1250050, "INR")).toBe("INR 12,500.50");
    expect(formatMinor(null, "INR")).toBe("—");
  });
});

describe("validateRegistration", () => {
  it("accepts a complete form", () => {
    expect(validateRegistration(validForm())).toEqual({});
  });

  it("flags mismatched passwords, short passwords and missing confirmation", () => {
    expect(validateRegistration(validForm({ adminPasswordConfirm: "other-secret-123" })).adminPasswordConfirm).toMatch(/match/);
    expect(validateRegistration(validForm({ adminPassword: "short", adminPasswordConfirm: "short" })).adminPassword).toBeTruthy();
    expect(validateRegistration(validForm({ adminPasswordConfirm: "" })).adminPasswordConfirm).toBeTruthy();
  });

  it("checks date order, amounts and formats", () => {
    const errors = validateRegistration(
      validForm({
        paidThroughDate: "2026-11-01",
        billingAmount: "-5",
        pendingAmount: "1.234",
        billingEmail: "nope",
        adminPhone: "12",
        adminUsername: "A B",
        slug: "Bad Slug",
      }),
    );
    expect(Object.keys(errors).sort()).toEqual(
      [
        "adminPhone",
        "adminUsername",
        "billingAmount",
        "billingEmail",
        "paidThroughDate",
        "pendingAmount",
        "slug",
      ].sort(),
    );
  });

  it("accepts an empty billing section but needs a currency for amounts", () => {
    const empty = validForm({
      billDate: "",
      billingEmail: "",
      paidThroughDate: "",
      billingAmount: "",
      pendingAmount: "",
      currency: "",
      managerName: "",
    });
    expect(validateRegistration(empty)).toEqual({});
    expect(buildCreatePayload(empty).billing).toEqual({
      billDate: null,
      billingEmail: null,
      paidThroughDate: null,
      billingAmountMinor: null,
      pendingAmountMinor: null,
      currency: null,
      managerName: null,
    });
    expect(Object.keys(validateRegistration({ ...empty, billingAmount: "10" }))).toEqual(["currency"]);
    expect(Object.keys(validateRegistration({ ...empty, billingEmail: "nope" }))).toEqual(["billingEmail"]);
  });

  it("reserves the platform realm slug", () => {
    expect(validateRegistration(validForm({ slug: "loctell" })).slug).toMatch(/reserved/);
  });
});

describe("buildCreatePayload", () => {
  it("never includes the password confirmation and sends exact minor-unit strings", () => {
    const payload = buildCreatePayload(validForm());
    const json = JSON.stringify(payload);
    expect(json).not.toContain("Confirm");
    expect(json).not.toContain("confirm");
    expect(json.match(/first-admin-secret-1/g)).toHaveLength(1);
    expect(payload.billing.billingAmountMinor).toBe("1250050");
    expect(payload.billing.pendingAmountMinor).toBe("0");
    expect(payload.address.addressLine2).toBeNull();
    expect(payload).not.toHaveProperty("permanentlyBlock");
  });
});

describe("editing", () => {
  const detail: PlatformOrganizationDetail = {
    organization: {
      id: "org-1",
      name: "North",
      slug: "north",
      status: "ACTIVE",
      createdAt: null,
      address: { addressLine1: "1 Road", addressLine2: null, city: "Pune", stateRegion: "MH", postalCode: "411001", country: "India" },
      billing: {
        billDate: "2026-12-01",
        billingEmail: "b@example.test",
        paidThroughDate: null,
        billingAmountMinor: 1250050,
        pendingAmountMinor: 5,
        currency: "USD",
        managerName: "Meera",
      },
      permanentlyBlockedAt: null,
      permanentBlockReason: null,
    },
    primaryAdmin: { userId: "u-1", username: "ada", firstName: "Ada", lastName: "L", phone: "+91 98450 12345", email: "a@example.test" },
  };

  it("loads exact amounts and ignores fixed fields and passwords in validation", () => {
    const form = formFromDetail(detail);
    expect(form.billingAmount).toBe("12500.50");
    expect(form.pendingAmount).toBe("0.05");
    expect(minorToMajor(null)).toBe("");
    expect(validateRegistration({ ...form, name: "", slug: "Bad Slug", adminUsername: "" }, "edit")).toEqual({});
    expect(validateRegistration({ ...form, adminFirstName: "", adminPhone: "" }, "edit", false)).toEqual({});
    expect(Object.keys(validateRegistration({ ...form, adminEmail: "nope" }, "edit"))).toEqual(["adminEmail"]);
  });

  it("never sends name, slug, username or a password in the edit payload", () => {
    const form = { ...formFromDetail(detail), adminPassword: "should-not-leak-1", adminPasswordConfirm: "should-not-leak-1" };
    const payload = buildUpdatePayload(form, true);
    const json = JSON.stringify(payload);
    expect(Object.keys(payload).sort()).toEqual(["address", "billing", "primaryAdmin"]);
    expect(Object.keys(payload.primaryAdmin ?? {}).sort()).toEqual(["email", "firstName", "lastName", "phone"]);
    expect(json).not.toContain("should-not-leak-1");
    expect(json).not.toContain("north");
    expect(payload.billing.billingAmountMinor).toBe("1250050");
    expect(buildUpdatePayload(form, false).primaryAdmin).toBeNull();
  });
});

describe("helpers", () => {
  it("suggests slugs and describes error codes", () => {
    expect(suggestSlug("  North Traders & Co. ")).toBe("north-traders-co");
    expect(describePlatformError("SLUG_TAKEN", "x")).toMatch(/slug/);
    expect(describePlatformError(undefined, "fallback")).toBe("fallback");
  });
});
