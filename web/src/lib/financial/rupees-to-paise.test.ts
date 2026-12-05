import { describe, expect, it } from "vitest";
import { MAX_PAISE, rupeesToPaise } from "./rupees-to-paise";

describe("rupeesToPaise", () => {
  it("converts common rupee inputs", () => {
    expect(rupeesToPaise("0.01")).toEqual({ ok: true, paise: "1" });
    expect(rupeesToPaise("1")).toEqual({ ok: true, paise: "100" });
    expect(rupeesToPaise("1.2")).toEqual({ ok: true, paise: "120" });
    expect(rupeesToPaise("1.20")).toEqual({ ok: true, paise: "120" });
  });

  it("rejects invalid and zero amounts", () => {
    expect(rupeesToPaise("")).toMatchObject({ ok: false });
    expect(rupeesToPaise("0")).toMatchObject({ ok: false });
    expect(rupeesToPaise("-1")).toMatchObject({ ok: false });
    expect(rupeesToPaise("abc")).toMatchObject({ ok: false });
    expect(rupeesToPaise("1.234")).toMatchObject({ ok: false });
  });

  it("rejects overflow beyond long range", () => {
    const tooLarge = (MAX_PAISE / BigInt(100) + BigInt(1)).toString();
    expect(rupeesToPaise(tooLarge)).toMatchObject({ ok: false });
  });
});