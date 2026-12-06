import { describe, it, expect } from "vitest";
import { readFileSync } from "node:fs";
import { wikiLicense } from "./wiki-pack-lib.mjs";

describe("llama-embedding arguments", () => {
  it("passes --no-escape so a backslash in a text is embedded as written", () => {
    const src = readFileSync(new URL("./embedding.mjs", import.meta.url), "utf8");
    const start = src.indexOf("function llamaEmbedding(");
    expect(start).toBeGreaterThan(-1);
    const body = src.slice(start, src.indexOf("execFile(bin, args", start));
    expect(body).toContain('"--no-escape"');
  });
});

describe("wikiLicense", () => {
  it("names Wikivoyage only when the pack has Wikivoyage guides", () => {
    expect(wikiLicense(false)).toBe("CC BY-SA 4.0 (Wikipedia)");
    expect(wikiLicense(true)).toBe("CC BY-SA 4.0 (Wikipedia, Wikivoyage)");
  });
});
