import { describe, expect, it } from "vitest";
import { parseSpringJsonLossless, transformPaiseIntegerFields } from "./parse-spring-json";
import { normalizeEntryDetail, normalizeOverview } from "../financial/normalize-spring";

const LARGE = "9007199254740993";

describe("parseSpringJsonLossless", () => {
  it("preserves paise integers above JavaScript MAX_SAFE_INTEGER", () => {
    const upstream = `{"totalBalancePaise":${LARGE},"ledgers":[{"ledgerId":"a","displayName":"L","businessId":"b","balancePaise":${LARGE}}]}`;
    const naive = JSON.parse(upstream) as { totalBalancePaise: number };
    expect(String(naive.totalBalancePaise)).not.toBe(LARGE);

    const parsed = parseSpringJsonLossless(upstream) as {
      totalBalancePaise: string;
      ledgers: Array<{
        ledgerId: string;
        displayName: string;
        businessId: string;
        balancePaise: string;
      }>;
    };
    expect(parsed.totalBalancePaise).toBe(LARGE);
    expect(parsed.ledgers[0].balancePaise).toBe(LARGE);

    const normalized = normalizeOverview(parsed);
    expect(normalized.totalBalancePaise).toBe(LARGE);
    expect(normalized.ledgers[0].balancePaise).toBe(LARGE);
  });

  it("does not rewrite paise-like text inside string values", () => {
    const upstream = `{"description":"notes {\\"amountPaise\\":9007199254740993} end","amountPaise":${LARGE},"page":2}`;
    const transformed = transformPaiseIntegerFields(upstream);
    expect(transformed).toContain('notes {\\"amountPaise\\":9007199254740993} end');
    expect(transformed).toContain(`"amountPaise":"${LARGE}"`);
    expect(transformed).toContain('"page":2');

    const parsed = parseSpringJsonLossless(upstream) as {
      description: string;
      amountPaise: string;
      page: number;
    };
    expect(parsed.description).toBe(`notes {"amountPaise":9007199254740993} end`);
    expect(parsed.amountPaise).toBe(LARGE);
    expect(parsed.page).toBe(2);
  });

  it("leaves nested unrelated string values unchanged", () => {
    const upstream =
      '{"meta":{"note":"field amountPaise:9007199254740993 in prose"},"balancePaise":' + LARGE + "}";
    const parsed = parseSpringJsonLossless(upstream) as {
      meta: { note: string };
      balancePaise: string;
    };
    expect(parsed.meta.note).toBe("field amountPaise:9007199254740993 in prose");
    expect(parsed.balancePaise).toBe(LARGE);
  });

  it("preserves ordinary numeric fields and non-integer tokens", () => {
    const upstream = '{"page":0,"size":25,"ratio":1.5,"amountPaise":100,"totalBalancePaise":100}';
    const parsed = parseSpringJsonLossless(upstream) as {
      page: number;
      size: number;
      ratio: number;
      amountPaise: string;
      totalBalancePaise: string;
    };
    expect(parsed.page).toBe(0);
    expect(parsed.size).toBe(25);
    expect(parsed.ratio).toBe(1.5);
    expect(parsed.amountPaise).toBe("100");
    expect(parsed.totalBalancePaise).toBe("100");
  });

  it("handles Unicode escapes inside strings without corrupting paise-like substrings", () => {
    const upstream = '{"reference":"\\u20b9123 \\\"amountPaise\\\":9","debitPaise":' + LARGE + "}";
    const parsed = parseSpringJsonLossless(upstream) as { reference: string; debitPaise: string };
    expect(parsed.reference).toBe('₹123 "amountPaise":9');
    expect(parsed.debitPaise).toBe(LARGE);
  });

  it("fails safely on malformed JSON", () => {
    expect(() => parseSpringJsonLossless('{"amountPaise":')).toThrow(SyntaxError);
    expect(() => parseSpringJsonLossless('{"unterminated":')).toThrow(SyntaxError);
  });

  it("covers all Phase 4 paise fields in one payload", () => {
    const upstream = `{
      "totalBalancePaise":${LARGE},
      "fromDate":"2025-01-01",
      "toDate":"2025-01-31",
      "netPrimaryPaiseMovement":${LARGE},
      "entries":[{"entryId":"e","ledgerId":"l","entryDate":"2025-01-01","entryEvent":"INVOICE","reference":null,"description":"d","amountPaise":${LARGE},"transferId":null,"reversesEntryId":null,"reversedByEntryId":null}],
      "page":0,"size":1,"totalCount":1,
      "id":"e","entryDate":"2025-01-01","description":"d","reference":null,"entryEvent":"INVOICE","amountPaise":${LARGE},
      "lines":[{"lineNumber":1,"accountId":"acc","debitPaise":${LARGE},"creditPaise":0}]
    }`;
    const parsed = parseSpringJsonLossless(upstream) as Parameters<typeof normalizeEntryDetail>[0];
    const entry = normalizeOverview({
      totalBalancePaise: LARGE,
      ledgers: [{ ledgerId: "l", displayName: "L", businessId: "b", balancePaise: LARGE }],
    });
    const detail = normalizeEntryDetail(parsed);
    expect(entry.totalBalancePaise).toBe(LARGE);
    expect(detail.amountPaise).toBe(LARGE);
    expect(detail.lines[0].debitPaise).toBe(LARGE);
    expect(detail.lines[0].creditPaise).toBe("0");
  });
});