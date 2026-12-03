import { describe, expect, it } from "vitest";
import { parseActivityFilters, validateActivityFilters } from "./activity-filters";

describe("activity filters", () => {
  it("parses URL query state", () => {
    const params = new URLSearchParams("fromDate=2025-01-01&toDate=2025-01-31&page=2&q=inv");
    const state = parseActivityFilters(params);
    expect(state.fromDate).toBe("2025-01-01");
    expect(state.page).toBe(2);
    expect(state.q).toBe("inv");
  });

  it("rejects single-character search", () => {
    const state = parseActivityFilters(new URLSearchParams("q=x"));
    expect(validateActivityFilters(state)).toMatch(/at least/i);
  });
});