import { describe, expect, it } from "vitest";
import { chunkRange, columnRanges, doneMarker, doneCovers } from "./parquet-ranges.mjs";

const col = (name, data, size, dict) => ({ meta_data: { path_in_schema: [name], data_page_offset: BigInt(data), total_compressed_size: BigInt(size), ...(dict != null ? { dictionary_page_offset: BigInt(dict) } : {}) } });
const md = {
  row_groups: [
    { columns: [col("text", 4, 100), col("page_id", 110, 10, 104), col("title", 120, 20), col("wikitext", 140, 1000000), col("infoboxes", 1000140, 50)] },
    { columns: [col("text", 1000190, 100), col("page_id", 1000290, 10), col("title", 1000300, 20), col("wikitext", 1000320, 1000000), col("infoboxes", 2000320, 50)] },
  ],
};

describe("chunkRange", () => {
  it("starts at the dictionary page when there is one", () => {
    expect(chunkRange(col("x", 110, 10, 104).meta_data)).toEqual([104, 114]);
    expect(chunkRange(col("x", 110, 10).meta_data)).toEqual([110, 120]);
  });
});

describe("columnRanges", () => {
  it("covers the chosen columns, merges neighbours, skips the rest", () => {
    const r = columnRanges(md, ["text", "page_id", "title", "infoboxes"], 1000);
    expect(r).toEqual([[4, 140], [1000140, 1000320], [2000320, 2000370]]);
    const bytes = r.reduce((a, [s, e]) => a + e - s, 0);
    expect(bytes).toBeLessThan(1000);
  });
  it("names a missing column", () => {
    expect(() => columnRanges(md, ["text", "nope"])).toThrow(/nope/);
  });
});

describe("a shard's .done marker", () => {
  it("covers a request for the same columns or fewer", () => {
    const done = doneMarker(["title", "page_id"]);
    expect(doneCovers(done, ["page_id", "title"])).toBe(true);
    expect(doneCovers(done, ["page_id"])).toBe(true);
  });
  it("doesn't cover a request with another column, or a marker that names none (written before columns were kept)", () => {
    expect(doneCovers(doneMarker(["page_id"]), ["page_id", "wikitext"])).toBe(false);
    expect(doneCovers("2026-12-01T10:00:00.000Z\n", ["page_id"])).toBe(false);
  });
});
