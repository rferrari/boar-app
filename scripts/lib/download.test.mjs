import { describe, it, expect, beforeEach } from "vitest";
import { existsSync, mkdtempSync, readFileSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { downloadOnce } from "./download.mjs";

describe("downloadOnce", () => {
  let dir;
  beforeEach(() => { dir = mkdtempSync(join(tmpdir(), "boar-dl-")); });

  it("leaves no file behind when the transfer fails partway, so the next run downloads again", () => {
    const file = join(dir, "law.html");
    expect(() => downloadOnce(file, (tmp) => { writeFileSync(tmp, "half"); throw new Error("connection reset"); })).toThrow("connection reset");
    expect(existsSync(file)).toBe(false);
    expect(existsSync(`${file}.part`)).toBe(false);
    downloadOnce(file, (tmp) => writeFileSync(tmp, "whole"));
    expect(readFileSync(file, "utf8")).toBe("whole");
  });

  it("reuses a finished download", () => {
    const file = join(dir, "book.tgz");
    writeFileSync(file, "cached");
    downloadOnce(file, () => { throw new Error("must not download"); });
    expect(readFileSync(file, "utf8")).toBe("cached");
  });
});
