import { describe, expect, it } from "vitest";
import { formatInrFromPaise } from "@/lib/money";
import {
  beginExportCreate,
  clearAllExportCreateAttempts,
  clearExportCreatesForOtherSessions,
  confirmExportCreate,
  discardExportCreate,
  loadExportCreate,
  type ExportAttemptScope,
} from "./export-attempt";
import type { ExportCreateBody } from "./export-contract";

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

const scope: ExportAttemptScope = {
  sessionId: "session-a",
  organizationId: "11111111-1111-4111-8111-111111111111",
  businessIds: ["33333333-3333-4333-8333-333333333333", "22222222-2222-4222-8222-222222222222"],
};

const body: ExportCreateBody = {
  reportType: "OVERVIEW",
  format: "CSV",
  parameters: {
    businessIds: ["22222222-2222-4222-8222-222222222222", "33333333-3333-4333-8333-333333333333"],
  },
};

describe("export create attempt persistence", () => {
  it("restores the same key after reload and blocks a changed request", () => {
    const storage = new MemoryStorage();
    const first = beginExportCreate(storage, scope, body, () => "export-key-12345678");
    expect(first.ok).toBe(true);
    const reloaded = new MemoryStorage();
    reloaded.setItem(storage.key(0) ?? "", storage.getItem(storage.key(0) ?? "") ?? "");
    const restored = loadExportCreate(reloaded, scope.sessionId, scope.organizationId);
    expect(restored?.idempotencyKey).toBe("export-key-12345678");
    expect(restored?.body.parameters.businessIds).toEqual([
      "22222222-2222-4222-8222-222222222222",
      "33333333-3333-4333-8333-333333333333",
    ]);
    const retry = beginExportCreate(reloaded, scope, body, () => "other-key-12345678");
    expect(retry.ok).toBe(true);
    if (retry.ok) {
      expect(retry.attempt.idempotencyKey).toBe("export-key-12345678");
    }
    const changed = beginExportCreate(
      reloaded,
      scope,
      { reportType: "ENTRY_SEARCH", format: "CSV", parameters: { textQuery: "rent", businessIds: scope.businessIds } },
      () => "fresh-key-12345678",
    );
    expect(changed.ok).toBe(false);
    if (!changed.ok) {
      expect(changed.attempt.idempotencyKey).toBe("export-key-12345678");
    }
    expect(formatInrFromPaise("9007199254740993")).toBe("₹90,071,992,547,409.93");
  });

  it("discards an attempt and drops it on logout or another session", () => {
    const storage = new MemoryStorage();
    beginExportCreate(storage, scope, body, () => "export-key-12345678");
    discardExportCreate(storage, scope);
    expect(loadExportCreate(storage, scope.sessionId, scope.organizationId)).toBeNull();

    beginExportCreate(storage, scope, body, () => "export-key-12345678");
    confirmExportCreate(storage, scope, "export-key-12345678");
    expect(loadExportCreate(storage, scope.sessionId, scope.organizationId)).toBeNull();

    beginExportCreate(storage, scope, body, () => "export-key-12345678");
    expect(loadExportCreate(storage, "session-b", scope.organizationId)).toBeNull();
    clearExportCreatesForOtherSessions(storage, "session-b");
    expect(loadExportCreate(storage, scope.sessionId, scope.organizationId)).toBeNull();

    beginExportCreate(storage, scope, body, () => "export-key-12345678");
    clearAllExportCreateAttempts(storage);
    expect(storage.length).toBe(0);
  });

  it("refuses to keep a download url or csv payload", () => {
    const storage = new MemoryStorage();
    expect(() =>
      beginExportCreate(
        storage,
        scope,
        { ...body, downloadUrl: "https://files.example/export.csv" } as ExportCreateBody,
        () => "export-key-12345678",
      ),
    ).toThrow(/export contents/);
    expect(storage.length).toBe(0);
  });
});
