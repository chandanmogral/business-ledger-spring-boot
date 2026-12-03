import { describe, expect, it, vi } from "vitest";

const query = vi.fn().mockResolvedValue({ rows: [] });
vi.mock("./db", () => ({
  getDbPool: () => ({ query }),
}));

import { updateBffSessionCsrfToken } from "./bff-session-repository";

describe("updateBffSessionCsrfToken", () => {
  it("updates web_bff.session with restricted role SQL", async () => {
    const hash = Buffer.from("csrf");
    await updateBffSessionCsrfToken("sess-id", hash);
    expect(query).toHaveBeenCalledWith(
      "UPDATE web_bff.session SET csrf_token_hash = $2 WHERE id = $1",
      ["sess-id", hash],
    );
    expect(query.mock.calls[0][0]).not.toContain("app.web_bff_session");
  });
});