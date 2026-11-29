import { describe, it, expect } from "vitest";
import { stripAll } from "./strip.mjs";
import { cleanMarkdown } from "./crypto-lib.mjs";
import { cleanWikivoyage } from "./wiki-pack-lib.mjs";

describe("stripAll", () => {
  it("repeats until nothing changes", () => {
    expect(stripAll("a <!-<!-- -->- x --> b", /<!--[\s\S]*?-->/g)).toBe("a  b");
  });
  it("is bounded on deeply nested input, and still leaves no tag", () => {
    const tags = "<".repeat(50000) + "a>".repeat(50000);
    const comments = "<!-".repeat(100000) + "<!-- -->" + "- -->".repeat(100000);
    const t0 = Date.now();
    const a = cleanMarkdown(tags);
    const b = cleanWikivoyage(comments);
    expect(Date.now() - t0).toBeLessThan(5000);
    expect(a).not.toMatch(/<\/?[A-Za-z]/);
    expect(b).not.toContain("<!--");
  });
});
