import { describe, expect, it } from "vitest";
import { PAYABLE_EVENTS, RECEIVABLE_EVENTS, eventTypesForDirection } from "./event-types";

describe("eventTypesForDirection", () => {
  it("omits transfer event types from posting choices", () => {
    const receivable = eventTypesForDirection("RECEIVABLE");
    const payable = eventTypesForDirection("PAYABLE");
    expect(receivable).toEqual(RECEIVABLE_EVENTS);
    expect(payable).toEqual(PAYABLE_EVENTS);
    for (const list of [receivable, payable]) {
      expect(list).not.toContain("TRANSFER_IN");
      expect(list).not.toContain("TRANSFER_OUT");
    }
  });
});