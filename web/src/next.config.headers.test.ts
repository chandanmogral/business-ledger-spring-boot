import { describe, expect, it } from "vitest";
import nextConfig from "../next.config";

type HeaderEntry = { key: string; value: string };
type HeadersRule = { source: string; headers: HeaderEntry[] };

describe("invite accept security headers", () => {
  it("sets no-store and no-referrer on invite accept page", async () => {
    const headers = (await nextConfig.headers?.()) ?? [];
    const inviteRule = headers.find((entry: HeadersRule) => entry.source === "/invite/accept");
    expect(inviteRule).toBeDefined();
    const map = new Map(inviteRule?.headers.map((header: HeaderEntry) => [header.key, header.value]));
    expect(map.get("Cache-Control")).toBe("no-store");
    expect(map.get("Referrer-Policy")).toBe("no-referrer");
  });
});