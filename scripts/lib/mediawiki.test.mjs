import { describe, it, expect, afterEach, vi } from "vitest";
import { get } from "./mediawiki.mjs";

const reply = (body, status = 200) => ({ ok: status < 400, status, text: async () => JSON.stringify(body) });

describe("get", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("throws a MediaWiki error sent with HTTP 200 instead of returning it as an empty last page", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => reply({ error: { code: "badcontinue", info: "Invalid continue param." } })));
    await expect(get("https://example.org/w/api.php?x")).rejects.toThrow(/badcontinue/);
  });

  it("retries maxlag, then returns the answer", async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(reply({ error: { code: "maxlag", info: "Waiting" } }))
      .mockResolvedValueOnce(reply({ query: { categorymembers: [] } }));
    vi.stubGlobal("fetch", fetch);
    await expect(get("https://example.org/w/api.php?x", { retryMs: 1 })).resolves.toEqual({ query: { categorymembers: [] } });
    expect(fetch).toHaveBeenCalledTimes(2);
  });
});
