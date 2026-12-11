import { describe, expect, it } from "vitest";
import { toggleBusinessSelection } from "./business-toggle";

const all = ["a", "b", "c"];

describe("toggleBusinessSelection", () => {
  it("selects one business from All businesses", () => {
    expect(toggleBusinessSelection([], "b", all)).toEqual(["b"]);
  });

  it("adds further businesses in list order", () => {
    expect(toggleBusinessSelection(["c"], "a", all)).toEqual(["a", "c"]);
  });

  it("unselects a selected business, and returns to All businesses when none is left", () => {
    expect(toggleBusinessSelection(["a", "b"], "a", all)).toEqual(["b"]);
    expect(toggleBusinessSelection(["b"], "b", all)).toEqual([]);
  });

  it("returns to All businesses when every business ends up selected", () => {
    expect(toggleBusinessSelection(["a", "b"], "c", all)).toEqual([]);
  });

  it("ignores businesses outside the list", () => {
    expect(toggleBusinessSelection(["a"], "zzz", all)).toEqual(["a"]);
    expect(toggleBusinessSelection(["zzz"], "a", all)).toEqual(["a"]);
  });
});
