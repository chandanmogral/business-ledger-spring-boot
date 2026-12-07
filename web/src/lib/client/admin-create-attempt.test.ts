import { describe, expect, it } from "vitest";
import {
  beginPendingAdminCreate,
  clearAllAdminCreateAttempts,
  clearPendingAdminCreate,
  loadPendingAdminCreate,
  type AdminCreateOperation,
} from "./admin-create-attempt";

class MemoryStorage implements Storage {
  private readonly values = new Map<string, string>();

  get length(): number {
    return this.values.size;
  }

  clear(): void {
    this.values.clear();
  }

  getItem(key: string): string | null {
    return this.values.get(key) ?? null;
  }

  key(index: number): string | null {
    return [...this.values.keys()][index] ?? null;
  }

  removeItem(key: string): void {
    this.values.delete(key);
  }

  setItem(key: string, value: string): void {
    this.values.set(key, value);
  }
}

const OPERATIONS: AdminCreateOperation[] = ["CREATE_BUSINESS", "CREATE_LEDGER", "CREATE_INVITATION"];

describe("admin create attempt persistence", () => {
  it("keeps the same key and body for each create after a reload in the same session", () => {
    const storage = new MemoryStorage();
    const bodies = {
      CREATE_BUSINESS: { name: "Shop" },
      CREATE_LEDGER: {
        businessId: "22222222-2222-4222-8222-222222222222",
        displayName: "Main",
        direction: "RECEIVABLE",
        orgBankAccountId: "bank",
        roleAccounts: { PRIMARY: "ar" },
      },
      CREATE_INVITATION: {
        inviteeEmail: "a@example.com",
        inviteeDisplayName: "A",
        proposedRole: "MEMBER",
      },
    };
    for (const operation of OPERATIONS) {
      beginPendingAdminCreate(storage, "sess-1", {
        operation,
        organizationId: "org-1",
        idempotencyKey: `key-${operation}-12345678`,
        body: bodies[operation],
      });
    }
    const reloaded = new MemoryStorage();
    for (let index = 0; index < storage.length; index += 1) {
      const key = storage.key(index);
      if (key) {
        reloaded.setItem(key, storage.getItem(key) ?? "");
      }
    }
    for (const operation of OPERATIONS) {
      const pending = loadPendingAdminCreate(reloaded, "sess-1", operation, "org-1");
      expect(pending?.idempotencyKey).toBe(`key-${operation}-12345678`);
      expect(pending?.body).toEqual(bodies[operation]);
      expect(pending?.ambiguous).toBe(true);
    }
    expect(loadPendingAdminCreate(reloaded, "sess-2", "CREATE_BUSINESS", "org-1")).toBeNull();
    expect(JSON.stringify([...Array(reloaded.length)].map((_, index) => reloaded.getItem(reloaded.key(index) ?? "")))).not.toContain(
      "invitationToken",
    );
  });

  it("refuses to store an invitation token and clears only the resolved attempt", () => {
    const storage = new MemoryStorage();
    expect(() =>
      beginPendingAdminCreate(storage, "sess-1", {
        operation: "CREATE_INVITATION",
        organizationId: "org-1",
        idempotencyKey: "invite-key-12345678",
        body: { invitationToken: "secret-token" },
      }),
    ).toThrow(/invitation secret/);
    beginPendingAdminCreate(storage, "sess-1", {
      operation: "CREATE_BUSINESS",
      organizationId: "org-1",
      idempotencyKey: "business-key-12345678",
      body: { name: "Shop" },
    });
    clearPendingAdminCreate(storage, "sess-1", "CREATE_BUSINESS", "org-1");
    expect(loadPendingAdminCreate(storage, "sess-1", "CREATE_BUSINESS", "org-1")).toBeNull();
    clearAllAdminCreateAttempts(storage);
    expect(storage.length).toBe(0);
  });
});
