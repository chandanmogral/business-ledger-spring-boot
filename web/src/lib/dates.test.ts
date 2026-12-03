import { describe, expect, it } from "vitest";
import { formatDateOnly, validateDateRange } from "./dates";

describe("dates", () => {
  it("renders API date-only values without shifting the day", () => {
    expect(formatDateOnly("2025-03-15")).toContain("15");
    expect(formatDateOnly("2025-03-15")).toContain("2025");
  });

  it("validates inclusive ranges", () => {
    expect(validateDateRange("2025-03-01", "2025-03-15")).toBeNull();
    expect(validateDateRange("2025-03-15", "2025-03-01")).not.toBeNull();
  });
});