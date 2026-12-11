export type BusinessAccessRole = "LEDGER_VIEWER" | "LEDGER_LOGGER" | "BUSINESS_ADMIN";

export const BUSINESS_ACCESS_ROLES: ReadonlyArray<{ value: BusinessAccessRole; label: string; hint: string }> = [
  { value: "LEDGER_VIEWER", label: "Viewer", hint: "Can view ledgers and reports" },
  { value: "LEDGER_LOGGER", label: "Logger", hint: "Can add entries" },
  { value: "BUSINESS_ADMIN", label: "Business admin", hint: "Manages the business, its ledgers and people" },
];

export function businessRoleLabel(role: string): string {
  return BUSINESS_ACCESS_ROLES.find((choice) => choice.value === role)?.label ?? role;
}

export function isBusinessAccessRole(value: string): value is BusinessAccessRole {
  return BUSINESS_ACCESS_ROLES.some((choice) => choice.value === value);
}

/** One business in a user's access. allLedgers covers every ledger, including ones added later. */
export type ProvisionAssignment = {
  businessId: string;
  role: BusinessAccessRole;
  allLedgers: boolean;
  ledgerIds: string[];
};

export type ProvisionUserInput = {
  firstName: string;
  lastName: string;
  phonePrimary: string;
  phoneSecondary?: string;
  email: string;
  addressLine1: string;
  addressLine2?: string;
  city: string;
  stateRegion: string;
  postalCode: string;
  username: string;
  password: string;
  confirmPassword: string;
  assignments: ProvisionAssignment[];
};

const USERNAME = /^[a-z0-9][a-z0-9._-]{1,31}$/;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function parseProvisionUser(input: ProvisionUserInput): { ok: true; body: Record<string, unknown> } | { ok: false; error: string } {
  const firstName = input.firstName.trim();
  const lastName = input.lastName.trim();
  const email = input.email.trim().toLowerCase();
  const username = input.username.trim().toLowerCase();
  if (!firstName || !lastName || !EMAIL.test(email) || !USERNAME.test(username)) {
    return { ok: false, error: "Enter the required name, email, and username." };
  }
  if (input.password.length < 12 || input.password === "admin123") {
    return { ok: false, error: "Use an initial password of at least 12 characters." };
  }
  if (input.password !== input.confirmPassword) {
    return { ok: false, error: "The password and confirmation do not match." };
  }
  if (!phoneOk(input.phonePrimary) || !textOk(input.addressLine1, 200) || !textOk(input.city, 80) || !textOk(input.stateRegion, 80) || input.postalCode.trim().length < 3 || input.postalCode.trim().length > 12) {
    return { ok: false, error: "Check the phone number and address." };
  }
  if (input.phoneSecondary?.trim() && !phoneOk(input.phoneSecondary)) {
    return { ok: false, error: "Check the second phone number." };
  }
  if (input.assignments.length === 0) {
    return { ok: false, error: "Give access to at least one business." };
  }
  const seen = new Set<string>();
  const assignments = [];
  for (const assignment of input.assignments) {
    if (seen.has(assignment.businessId)) {
      return { ok: false, error: "Select each business once." };
    }
    seen.add(assignment.businessId);
    if (!isBusinessAccessRole(assignment.role)) {
      return { ok: false, error: "Choose an access level for each business." };
    }
    const everyLedger = assignment.allLedgers || assignment.role === "BUSINESS_ADMIN";
    const ledgerIds = everyLedger ? [] : [...new Set(assignment.ledgerIds)];
    if (!everyLedger && ledgerIds.length === 0) {
      return { ok: false, error: "Pick at least one ledger, or choose All ledgers." };
    }
    assignments.push({ businessId: assignment.businessId, role: assignment.role, ledgerIds });
  }
  return {
    ok: true,
    body: {
      firstName,
      lastName,
      phonePrimary: input.phonePrimary.trim(),
      phoneSecondary: input.phoneSecondary?.trim() || undefined,
      email,
      addressLine1: input.addressLine1.trim(),
      addressLine2: input.addressLine2?.trim() || undefined,
      city: input.city.trim(),
      stateRegion: input.stateRegion.trim(),
      postalCode: input.postalCode.trim(),
      username,
      password: input.password,
      assignments,
    },
  };
}

export function omitSecretFields(body: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(Object.entries(body).filter(([key]) => key !== "password" && key !== "confirmPassword" && key !== "passwordHash"));
}

export function provisionBodyOmitsConfirmation(body: Record<string, unknown>): boolean {
  return !("confirmPassword" in body) && !("passwordHash" in body);
}

export function usersTabVisible(capabilities: string[]): boolean {
  return capabilities.includes("admin.organization") || capabilities.includes("admin.business");
}

export function usersCreateVisible(capabilities: string[]): boolean {
  return capabilities.includes("admin.organization");
}

const ATTEMPT_PREFIX = "bl-provision-user:v1:";

export function saveProvisionAttempt(
  storage: Storage,
  sessionId: string,
  organizationId: string,
  idempotencyKey: string,
  body: Record<string, unknown>,
): void {
  if ("password" in body || "confirmPassword" in body || "passwordHash" in body) {
    throw new Error("Refusing to store a password");
  }
  storage.setItem(
    `${ATTEMPT_PREFIX}${sessionId}:${organizationId}`,
    JSON.stringify({ idempotencyKey, body }),
  );
}

export function clearProvisionAttempt(storage: Storage, sessionId: string, organizationId: string): void {
  storage.removeItem(`${ATTEMPT_PREFIX}${sessionId}:${organizationId}`);
}

export function loadProvisionAttempt(
  storage: Storage,
  sessionId: string,
  organizationId: string,
): { idempotencyKey: string; body: Record<string, unknown> } | null {
  const raw = storage.getItem(`${ATTEMPT_PREFIX}${sessionId}:${organizationId}`);
  if (!raw || raw.includes("password")) {
    return null;
  }
  const parsed = JSON.parse(raw) as { idempotencyKey?: string; body?: Record<string, unknown> };
  if (!parsed.idempotencyKey || parsed.idempotencyKey.length < 8 || !parsed.body) {
    return null;
  }
  return { idempotencyKey: parsed.idempotencyKey, body: parsed.body };
}

function phoneOk(value: string): boolean {
  const phone = value.trim();
  const digits = phone.replace(/\D/g, "").length;
  return digits >= 7 && digits <= 15 && /^[0-9+().\-\s]+$/.test(phone);
}

function textOk(value: string, max: number): boolean {
  const text = value.trim();
  return text.length >= 1 && text.length <= max;
}
