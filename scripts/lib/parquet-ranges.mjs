// Byte ranges of some columns in a parquet file, from its metadata (hyparquet's parquetMetadata shape), for
// scripts/fetch-parquet-columns.mjs.

/** Start and end (exclusive) of one column chunk: from its dictionary page, if any, over its compressed size. */
export function chunkRange(meta) {
  const data = Number(meta.data_page_offset);
  const dict = meta.dictionary_page_offset == null ? null : Number(meta.dictionary_page_offset);
  const start = dict != null && dict > 0 && dict < data ? dict : data;
  return [start, start + Number(meta.total_compressed_size)];
}

/**
 * [start, end) ranges covering the named columns in every row group, sorted, with ranges closer than `gap` bytes merged
 * (fewer requests for a few skipped bytes). Throws if a column isn't in the file.
 */
export function columnRanges(metadata, columns, gap = 65536) {
  const want = new Set(columns);
  const seen = new Set();
  const raw = [];
  for (const rg of metadata.row_groups) {
    for (const c of rg.columns) {
      const name = c.meta_data.path_in_schema.join(".");
      if (!want.has(name)) continue;
      seen.add(name);
      raw.push(chunkRange(c.meta_data));
    }
  }
  const missing = columns.filter((c) => !seen.has(c));
  if (missing.length) throw new Error(`columns not in the file: ${missing.join(", ")}`);
  raw.sort((a, b) => a[0] - b[0]);
  const out = [];
  for (const [s, e] of raw) {
    const last = out[out.length - 1];
    if (last && s - last[1] <= gap) last[1] = Math.max(last[1], e);
    else out.push([s, e]);
  }
  return out;
}

/** The text of a shard's <file>.done: when it finished and the columns it holds. */
export function doneMarker(columns) {
  return `${new Date().toISOString()}\ncolumns ${[...columns].sort().join(",")}\n`;
}

/** Whether a shard whose .done reads `text` holds every column in `columns` (a marker without a columns line doesn't). */
export function doneCovers(text, columns) {
  const line = text.split("\n").find((l) => l.startsWith("columns "));
  if (!line) return false;
  const have = new Set(line.slice("columns ".length).split(","));
  return columns.every((c) => have.has(c));
}
