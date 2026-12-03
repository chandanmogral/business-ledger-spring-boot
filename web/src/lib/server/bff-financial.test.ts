import { describe, expect, it } from "vitest";
import { ledgerAllowedInBusinessScope, parseScopeFromRequestUrl } from "./bff-financial";

describe("bff financial scope", () => {
  it("parses org and business query params", () => {
    const url = new URL("https://example.test/api/bff/financial/overview?org=org-1&business=a,b");
    expect(parseScopeFromRequestUrl(url)).toEqual({
      organizationId: "org-1",
      businessIds: ["a", "b"],
    });
  });

  it("enforces selected business narrowing", () => {
    const scope = { organizationId: "org-1", businessIds: ["biz-a"] };
    expect(ledgerAllowedInBusinessScope("biz-a", scope)).toBe(true);
    expect(ledgerAllowedInBusinessScope("biz-b", scope)).toBe(false);
    expect(ledgerAllowedInBusinessScope("biz-b", { organizationId: "org-1", businessIds: [] })).toBe(true);
  });
});