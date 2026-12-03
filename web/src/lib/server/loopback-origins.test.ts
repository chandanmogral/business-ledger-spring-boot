import { describe, expect, it } from "vitest";
import { assertLocalLoopbackOriginsOnly, isHttpLoopbackOrigin } from "./loopback-origins";

describe("loopback origins", () => {
  it("accepts HTTP localhost and 127.0.0.1", () => {
    expect(isHttpLoopbackOrigin("http://127.0.0.1:3000")).toBe(true);
    expect(isHttpLoopbackOrigin("http://localhost:3000")).toBe(true);
    expect(() =>
      assertLocalLoopbackOriginsOnly(["http://127.0.0.1:3000", "http://localhost:3000"]),
    ).not.toThrow();
  });

  it("rejects HTTPS, wildcards, and non-loopback hosts", () => {
    expect(() => assertLocalLoopbackOriginsOnly(["https://127.0.0.1:3000"])).toThrow();
    expect(() => assertLocalLoopbackOriginsOnly(["http://app.example:3000"])).toThrow();
    expect(() => assertLocalLoopbackOriginsOnly(["http://*"])).toThrow();
  });
});