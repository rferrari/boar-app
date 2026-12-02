import { describe, it, expect } from "vitest";
import { Readable } from "node:stream";
import { commandLines, fileLines, lines } from "./lines.mjs";

describe("lines", () => {
  it("splits on \\n only, keeping U+2028 and lone \\r inside a record, across chunk and UTF-8 boundaries", async () => {
    const text = `${JSON.stringify({ d: "a b\rc" })}\r\n\n{"x":"é"}`;
    const bytes = Buffer.from(text, "utf8");
    const cut = bytes.indexOf(0xa9); // inside "é"
    const out = [];
    for await (const l of lines(Readable.from([bytes.subarray(0, 5), bytes.subarray(5, cut), bytes.subarray(cut)]))) out.push(JSON.parse(l));
    expect(out).toEqual([{ d: "a b\rc" }, { x: "é" }]);
  });
});

describe("commandLines and fileLines", () => {
  const all = async (it) => { const out = []; for await (const l of it) out.push(l); return out; };
  it("gives a command's lines and fails when it exits with an error (a truncated .bz2 for bzcat)", async () => {
    expect(await all(commandLines("sh", ["-c", "printf 'a\\nb\\n'"]))).toEqual(["a", "b"]);
    await expect(all(commandLines("sh", ["-c", "printf 'a\\n'; exit 2"]))).rejects.toThrow(/exited 2/);
  });
  it("fails on a .gz file that can't be read", async () => {
    await expect(all(fileLines("/nonexistent/boar-test.gz"))).rejects.toThrow(/ENOENT/);
  });
});
