/**
 * Platform organization registration: shared types, browser-side validation and exact money conversion.
 * Billing amounts travel as whole minor units (paise/cents) in decimal strings — never floating point.
 */

export const BILLING_CURRENCIES = ["INR", "USD", "EUR", "GBP", "AED", "SGD", "AUD", "CAD"] as const;
export type BillingCurrency = (typeof BILLING_CURRENCIES)[number];

/** Mirrors PlatformOrganizationService.MAX_AMOUNT_MINOR. */
export const MAX_AMOUNT_MINOR = BigInt("100000000000000");
/** Mirrors PasswordPolicy.MIN_LENGTH on the API. */
export const PASSWORD_MIN_LENGTH = 12;

export type OrganizationStatus = "ACTIVE" | "SUSPENDED" | "PERMANENTLY_BLOCKED";

export type PlatformOrganization = {
  id: string;
  name: string;
  slug: string;
  status: OrganizationStatus;
  createdAt: string | null;
  address: {
    addressLine1: string | null;
    addressLine2: string | null;
    city: string | null;
    stateRegion: string | null;
    postalCode: string | null;
    country: string | null;
  } | null;
  billing: {
    billDate: string | null;
    billingEmail: string | null;
    paidThroughDate: string | null;
    billingAmountMinor: number | null;
    pendingAmountMinor: number | null;
    currency: string | null;
    managerName: string | null;
  } | null;
  permanentlyBlockedAt: string | null;
  permanentBlockReason: string | null;
};

export type PrimaryAdmin = {
  userId: string;
  username: string | null;
  firstName: string | null;
  lastName: string | null;
  phone: string | null;
  email: string;
};

export type PlatformOrganizationDetail = {
  organization: PlatformOrganization;
  primaryAdmin: PrimaryAdmin | null;
};

/** "create" registers a new organization; "edit" changes an existing one, whose name, slug and username are fixed. */
export type FormMode = "create" | "edit";

export type CreatedOrganization = {
  organization: PlatformOrganization;
  firstAdmin: { userId: string; username: string; passwordChangeRequired: boolean };
};

export type RegistrationForm = {
  name: string;
  slug: string;
  addressLine1: string;
  addressLine2: string;
  city: string;
  stateRegion: string;
  postalCode: string;
  country: string;
  billDate: string;
  billingEmail: string;
  paidThroughDate: string;
  billingAmount: string;
  pendingAmount: string;
  currency: string;
  managerName: string;
  adminFirstName: string;
  adminLastName: string;
  adminPhone: string;
  adminEmail: string;
  adminUsername: string;
  adminPassword: string;
  /** Browser-only. Never part of the request payload. */
  adminPasswordConfirm: string;
};

export type RegistrationField = keyof RegistrationForm;
export type FieldErrors = Partial<Record<RegistrationField, string>>;

export function emptyRegistrationForm(): RegistrationForm {
  return {
    name: "",
    slug: "",
    addressLine1: "",
    addressLine2: "",
    city: "",
    stateRegion: "",
    postalCode: "",
    country: "India",
    billDate: "",
    billingEmail: "",
    paidThroughDate: "",
    billingAmount: "",
    pendingAmount: "",
    currency: "INR",
    managerName: "",
    adminFirstName: "",
    adminLastName: "",
    adminPhone: "",
    adminEmail: "",
    adminUsername: "",
    adminPassword: "",
    adminPasswordConfirm: "",
  };
}

/** 125050 → "1250.50": the editable text for a stored minor-unit amount. */
export function minorToMajor(minor: number | null | undefined): string {
  if (minor === null || minor === undefined) {
    return "";
  }
  const value = BigInt(minor);
  return `${value / BigInt(100)}.${(value % BigInt(100)).toString().padStart(2, "0")}`;
}

/** The edit form for a loaded organization. Password fields stay empty: they are not part of an edit. */
export function formFromDetail(detail: PlatformOrganizationDetail): RegistrationForm {
  const { organization, primaryAdmin } = detail;
  const address = organization.address;
  const billing = organization.billing;
  return {
    ...emptyRegistrationForm(),
    name: organization.name,
    slug: organization.slug,
    addressLine1: address?.addressLine1 ?? "",
    addressLine2: address?.addressLine2 ?? "",
    city: address?.city ?? "",
    stateRegion: address?.stateRegion ?? "",
    postalCode: address?.postalCode ?? "",
    country: address?.country ?? "India",
    billDate: billing?.billDate ?? "",
    billingEmail: billing?.billingEmail ?? "",
    paidThroughDate: billing?.paidThroughDate ?? "",
    billingAmount: minorToMajor(billing?.billingAmountMinor),
    pendingAmount: minorToMajor(billing?.pendingAmountMinor),
    currency: billing?.currency ?? "",
    managerName: billing?.managerName ?? "",
    adminFirstName: primaryAdmin?.firstName ?? "",
    adminLastName: primaryAdmin?.lastName ?? "",
    adminPhone: primaryAdmin?.phone ?? "",
    adminEmail: primaryAdmin?.email ?? "",
    adminUsername: primaryAdmin?.username ?? "",
  };
}

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
const SLUG = /^[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?$/;
const USERNAME = /^[a-z0-9][a-z0-9._-]{1,31}$/;
const POSTAL = /^[A-Za-z0-9][A-Za-z0-9 -]{1,10}[A-Za-z0-9]$/;
const PHONE = /^[0-9+().\- ]+$/;
const ISO_DATE = /^\d{4}-\d{2}-\d{2}$/;
const AMOUNT = /^\d{1,13}(?:\.\d{1,2})?$/;

/** "1,250.5" → 125050n. Returns null for anything that is not a nonnegative amount with at most two decimals. */
export function majorToMinor(text: string): bigint | null {
  const cleaned = text.trim().replace(/,/g, "");
  if (!AMOUNT.test(cleaned)) {
    return null;
  }
  const [whole, fraction = ""] = cleaned.split(".");
  const minor = BigInt(whole) * BigInt(100) + BigInt(fraction.padEnd(2, "0"));
  return minor > MAX_AMOUNT_MINOR ? null : minor;
}

/** 125050 + "INR" → "INR 1,250.50". Grouping is plain thousands so it is currency-neutral. */
export function formatMinor(minor: number | null | undefined, currency: string | null | undefined): string {
  if (minor === null || minor === undefined) {
    return "—";
  }
  const value = BigInt(minor);
  const whole = (value / BigInt(100)).toString().replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  const fraction = (value % BigInt(100)).toString().padStart(2, "0");
  return `${currency ?? ""} ${whole}.${fraction}`.trim();
}

/** A slug suggestion from the organization name. */
export function suggestSlug(name: string): string {
  return name
    .toLowerCase()
    .normalize("NFKD")
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 40)
    .replace(/-+$/g, "");
}

function requireText(errors: FieldErrors, form: RegistrationForm, field: RegistrationField, label: string, max: number) {
  const value = String(form[field]).trim();
  if (!value) {
    errors[field] = `${label} is required.`;
  } else if (value.length > max) {
    errors[field] = `${label} must be ${max} characters or fewer.`;
  }
}

/**
 * Field-level validation that mirrors the API rules. Returns an empty object when the form can be submitted.
 * In edit mode the fixed fields (name, slug, username) and the password are not checked, and the administrator
 * fields are skipped entirely when the organization has no administrator on record.
 */
export function validateRegistration(
  form: RegistrationForm,
  mode: FormMode = "create",
  hasAdmin = true,
): FieldErrors {
  const errors: FieldErrors = {};

  if (mode === "create") {
    requireText(errors, form, "name", "Organization name", 120);
    if (!SLUG.test(form.slug.trim().toLowerCase())) {
      errors.slug = "Use 1–40 lowercase letters, digits or hyphens, starting and ending with a letter or digit.";
    } else if (form.slug.trim().toLowerCase() === "loctell") {
      errors.slug = "This slug is reserved.";
    }
  }

  requireText(errors, form, "addressLine1", "Address line 1", 200);
  if (form.addressLine2.trim().length > 200) {
    errors.addressLine2 = "Address line 2 must be 200 characters or fewer.";
  }
  requireText(errors, form, "city", "City", 80);
  requireText(errors, form, "stateRegion", "State or province", 80);
  if (!form.postalCode.trim()) {
    errors.postalCode = "Postal code is required.";
  } else if (!POSTAL.test(form.postalCode.trim())) {
    errors.postalCode = "Enter 3–12 letters, digits, spaces or hyphens.";
  }
  requireText(errors, form, "country", "Country", 80);

  // Every billing field is optional; whatever is entered must be valid.
  if (form.billDate && !ISO_DATE.test(form.billDate)) {
    errors.billDate = "Enter a valid date.";
  }
  if (form.paidThroughDate && !ISO_DATE.test(form.paidThroughDate)) {
    errors.paidThroughDate = "Enter a valid date.";
  } else if (form.paidThroughDate && ISO_DATE.test(form.billDate) && form.paidThroughDate < form.billDate) {
    errors.paidThroughDate = "Paid-through date cannot be before the bill date.";
  }
  if (form.billingEmail.trim() && !EMAIL.test(form.billingEmail.trim())) {
    errors.billingEmail = "Enter a valid billing email address.";
  }
  if (form.billingAmount.trim() && majorToMinor(form.billingAmount) === null) {
    errors.billingAmount = "Enter an amount of zero or more with up to two decimals.";
  }
  if (form.pendingAmount.trim() && majorToMinor(form.pendingAmount) === null) {
    errors.pendingAmount = "Enter an amount of zero or more with up to two decimals.";
  }
  if (form.currency && !(BILLING_CURRENCIES as readonly string[]).includes(form.currency)) {
    errors.currency = "Choose a supported currency.";
  } else if (!form.currency && (form.billingAmount.trim() || form.pendingAmount.trim())) {
    errors.currency = "Choose a currency for the amounts.";
  }
  if (form.managerName.trim().length > 120) {
    errors.managerName = "Manager name must be 120 characters or fewer.";
  }

  if (!hasAdmin) {
    return errors;
  }
  requireText(errors, form, "adminFirstName", "First name", 80);
  requireText(errors, form, "adminLastName", "Last name", 80);
  const phone = form.adminPhone.trim();
  if (!phone) {
    errors.adminPhone = "Phone is required.";
  } else if (phone.length > 20 || !PHONE.test(phone) || phone.replace(/\D/g, "").length < 7) {
    errors.adminPhone = "Enter a phone number with at least 7 digits.";
  }
  if (!EMAIL.test(form.adminEmail.trim())) {
    errors.adminEmail = "Enter a valid email address.";
  }
  if (mode === "edit") {
    return errors;
  }
  if (!USERNAME.test(form.adminUsername.trim().toLowerCase())) {
    errors.adminUsername = "Use 2–32 lowercase letters, digits, dots, hyphens or underscores.";
  }
  if (form.adminPassword.length < PASSWORD_MIN_LENGTH || form.adminPassword.length > 200) {
    errors.adminPassword = `Use at least ${PASSWORD_MIN_LENGTH} characters.`;
  }
  if (!form.adminPasswordConfirm) {
    errors.adminPasswordConfirm = "Confirm the password.";
  } else if (form.adminPasswordConfirm !== form.adminPassword) {
    errors.adminPasswordConfirm = "Passwords do not match.";
  }
  return errors;
}

/**
 * The exact API payload. The password confirmation is deliberately absent: it never leaves the browser.
 * Call only after {@link validateRegistration} returns no errors.
 */
export function buildCreatePayload(form: RegistrationForm) {
  return {
    name: form.name.trim(),
    slug: form.slug.trim().toLowerCase(),
    ...addressAndBilling(form),
    firstAdmin: {
      firstName: form.adminFirstName.trim(),
      lastName: form.adminLastName.trim(),
      phone: form.adminPhone.trim(),
      email: form.adminEmail.trim(),
      username: form.adminUsername.trim().toLowerCase(),
      password: form.adminPassword,
    },
  };
}

/** The edit payload. Name, slug, username and passwords are fixed or not editable, so they are never sent. */
export function buildUpdatePayload(form: RegistrationForm, hasAdmin: boolean) {
  return {
    ...addressAndBilling(form),
    primaryAdmin: hasAdmin
      ? {
          firstName: form.adminFirstName.trim(),
          lastName: form.adminLastName.trim(),
          phone: form.adminPhone.trim(),
          email: form.adminEmail.trim(),
        }
      : null,
  };
}

function addressAndBilling(form: RegistrationForm) {
  const blank = (value: string) => (value.trim() ? value.trim() : null);
  return {
    address: {
      addressLine1: form.addressLine1.trim(),
      addressLine2: blank(form.addressLine2),
      city: form.city.trim(),
      stateRegion: form.stateRegion.trim(),
      postalCode: form.postalCode.trim(),
      country: form.country.trim(),
    },
    billing: {
      billDate: form.billDate || null,
      billingEmail: blank(form.billingEmail),
      paidThroughDate: form.paidThroughDate || null,
      billingAmountMinor: form.billingAmount.trim() ? (majorToMinor(form.billingAmount) ?? BigInt(0)).toString() : null,
      pendingAmountMinor: form.pendingAmount.trim() ? (majorToMinor(form.pendingAmount) ?? BigInt(0)).toString() : null,
      currency: form.currency || null,
      managerName: blank(form.managerName),
    },
  };
}

/** Actionable text for API error codes surfaced by the BFF. */
export function describePlatformError(code: string | undefined, fallback: string): string {
  switch (code) {
    case "SLUG_TAKEN":
      return "That slug is already used by another organization. Choose a different slug.";
    case "ADMIN_IDENTITY_TAKEN":
      return "That administrator email already belongs to an account. Use a different email.";
    case "ADMIN_EMAIL_TAKEN":
      return "That administrator email already belongs to another account. Use a different email.";
    case "PASSWORD_POLICY":
      return `The password does not meet the policy. Use at least ${PASSWORD_MIN_LENGTH} characters and avoid default passwords.`;
    case "ORGANIZATION_PERMANENTLY_BLOCKED":
      return "This organization is permanently blocked and can no longer be changed.";
    case "CONFIRMATION_MISMATCH":
      return "The confirmation did not match the organization slug.";
    case "FORBIDDEN":
      return "Your session is not allowed to do this. Sign in again as a platform administrator.";
    case "UPSTREAM_UNAVAILABLE":
      return "The server could not be reached. Nothing was changed; try again shortly.";
    default:
      return fallback;
  }
}
