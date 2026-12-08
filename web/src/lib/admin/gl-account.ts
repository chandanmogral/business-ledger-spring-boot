export const GL_ACCOUNT_TYPES = ["ASSET", "LIABILITY", "EQUITY", "REVENUE", "EXPENSE"] as const;
export type GlAccountType = (typeof GL_ACCOUNT_TYPES)[number];
export type NormalBalance = "DEBIT" | "CREDIT";

const NORMAL_BALANCE: Record<GlAccountType, NormalBalance> = {
  ASSET: "DEBIT",
  LIABILITY: "CREDIT",
  EQUITY: "CREDIT",
  REVENUE: "CREDIT",
  EXPENSE: "DEBIT",
};

const ACCOUNT_FIELDS = new Set(["code", "name", "accountType", "normalBalance", "parentAccountId"]);
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

export type CreateGlAccountBody = {
  code: string;
  name: string;
  accountType: GlAccountType;
  normalBalance: NormalBalance;
  parentAccountId?: string;
};

export type GlAccountListRow = {
  id: string;
  code: string;
  name: string;
  accountType: string;
  normalBalance?: string;
  parentAccountId?: string | null;
};

export function normalBalanceFor(accountType: GlAccountType): NormalBalance {
  return NORMAL_BALANCE[accountType];
}

export function isGlAccountType(value: string): value is GlAccountType {
  return (GL_ACCOUNT_TYPES as readonly string[]).includes(value);
}

export function parseCreateGlAccountBody(input: unknown): { ok: true; body: CreateGlAccountBody } | { ok: false } {
  if (!input || typeof input !== "object" || Array.isArray(input)) {
    return { ok: false };
  }
  const record = input as Record<string, unknown>;
  for (const key of Object.keys(record)) {
    if (!ACCOUNT_FIELDS.has(key)) {
      return { ok: false };
    }
  }
  if (typeof record.code !== "string" || typeof record.name !== "string" || typeof record.accountType !== "string") {
    return { ok: false };
  }
  const code = record.code.trim();
  const name = record.name.trim();
  if (!code || code.length > 32 || !name || !isGlAccountType(record.accountType)) {
    return { ok: false };
  }
  if (record.normalBalance !== "DEBIT" && record.normalBalance !== "CREDIT") {
    return { ok: false };
  }
  if (normalBalanceFor(record.accountType) !== record.normalBalance) {
    return { ok: false };
  }
  const body: CreateGlAccountBody = {
    code,
    name,
    accountType: record.accountType,
    normalBalance: record.normalBalance,
  };
  if ("parentAccountId" in record && record.parentAccountId != null) {
    if (typeof record.parentAccountId !== "string" || !UUID_PATTERN.test(record.parentAccountId)) {
      return { ok: false };
    }
    body.parentAccountId = record.parentAccountId;
  }
  return { ok: true, body };
}

export function mergeCreatedAccount<T extends { id: string; code: string }>(accounts: T[], created: T): T[] {
  const next = accounts.filter((row) => row.id !== created.id);
  next.push(created);
  next.sort((left, right) => left.code.localeCompare(right.code) || left.id.localeCompare(right.id));
  return next;
}
