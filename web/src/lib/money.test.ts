import { describe, expect, it } from "vitest";
import { formatInrFromPaise, paiseToBigInt, paiseToJsonString, sumPaise } from "./money";

describe("money", () => {
  it("formats INR from paise without floating point drift", () => {
    expect(formatInrFromPaise("123456")).toBe("₹1,234.56");
    expect(formatInrFromPaise(-250)).toBe("−₹2.50");
  });

  it("handles values above JavaScript MAX_SAFE_INTEGER", () => {
    const large = (BigInt(Number.MAX_SAFE_INTEGER) + BigInt(1)).toString();
    expect(paiseToJsonString(large)).toBe(large);
    expect(sumPaise(["1", large])).toBe((BigInt(large) + BigInt(1)).toString());
  });

  it("rejects malformed paise", () => {
    expect(() => paiseToBigInt("12.34")).toThrow();
  });

  it("rejects unsafe JavaScript number paise", () => {
    expect(() => paiseToJsonString(9007199254740993)).toThrow(/safe-integer/i);
  });
});