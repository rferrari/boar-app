#!/usr/bin/env node
// Downloads only some columns of remote parquet files (FineWiki shards), for build-wiki-pack.mjs. Each shard becomes a
// local *sparse* file at its full size: the footer and the byte ranges of the chosen columns are written at their own
// offsets and the rest stays a hole, so hyparquet reads it like the whole file as long as only those columns are asked
// for. A shard's text column is a third of the file (wikitext, the largest, is skipped).
//
//   node scripts/fetch-parquet-columns.mjs --out-dir DIR --columns page_id,title,text,infoboxes URL [URL ...]
//
// Resumable: finished ranges are listed in <file>.ranges (for the remote size and ETag in <file>.source); a shard is complete
// when <file>.done names every column asked for and the shard is there at the size it records.
import { appendFileSync, closeSync, existsSync, ftruncateSync, mkdirSync, openSync, readFileSync, rmSync, statSync, writeSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { parseArgs } from "node:util";
import { parquetMetadataAsync } from "hyparquet";
import { columnRanges, doneMarker, keepRanges, shardComplete, sourceIdentity } from "./lib/parquet-ranges.mjs";

const UA = process.env.FETCH_USER_AGENT ?? "Mozilla/5.0 (X11; Linux x86_64) parquet-column-fetch/1.0";
const log = (m) => console.log(`[${new Date().toISOString().slice(11, 19)}] ${m}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const { values, positionals } = parseArgs({
  allowPositionals: true,
  options: { "out-dir": { type: "string" }, columns: { type: "string" }, parallel: { type: "string", default: "6" } },
});
if (!values["out-dir"] || !values.columns || !positionals.length) {
  console.log("usage: fetch-parquet-columns.mjs --out-dir DIR --columns a,b,c [--parallel 6] URL [URL ...]");
  process.exit(1);
}
const columns = values.columns.split(",");
const parallel = Number(values.parallel);
if (!Number.isInteger(parallel) || parallel < 1) {
  console.log(`--parallel must be a whole number of at least 1, not ${values.parallel}`);
  process.exit(1);
}
mkdirSync(values["out-dir"], { recursive: true });

/** The signed CDN URL behind a Hub "resolve" URL (one Hub request; the CDN serves the ranges). */
async function signed(url, attempt = 0) {
  try {
    return await signedSized(url);
  } catch (e) {
    if (attempt >= 8) throw e;
    log(`${url}: ${e.message}; retry ${attempt + 1}`);
    await sleep(Math.min(60000, 2000 * 2 ** attempt));
    return signed(url, attempt + 1);
  }
}

async function signedOnce(url) {
  const res = await fetch(url, { method: "HEAD", redirect: "manual", headers: { "User-Agent": UA }, signal: AbortSignal.timeout(60000) });
  if (res.status >= 400) throw new Error(`HEAD ${url}: HTTP ${res.status}`);
  const loc = res.headers.get("location");
  // The ETag tells a changed upstream file from the one a partial shard was fetched from, even at the same size.
  if (res.status >= 300 && res.status < 400 && loc) {
    return { url: new URL(loc, url).href, size: Number(res.headers.get("x-linked-size")), etag: res.headers.get("x-linked-etag") ?? res.headers.get("etag") };
  }
  const size = Number(res.headers.get("content-length"));
  return { url, size, etag: res.headers.get("etag") };
}

/** signedOnce, refusing a size that can't be a parquet file's (a missing header reads as 0). */
async function signedSized(url) {
  const s = await signedOnce(url);
  if (!Number.isFinite(s.size) || s.size <= 8) throw new Error(`HEAD ${url}: no usable file size (${s.size})`);
  return s;
}

async function range(src, start, end, attempt = 0) {
  try {
    // A range is a few MB: 5 minutes is a stalled connection, not a slow one.
    const res = await fetch(src.url, { headers: { Range: `bytes=${start}-${end - 1}`, "User-Agent": UA }, signal: AbortSignal.timeout(300000) });
    if (res.status === 403 || res.status === 401 || res.status === 404) throw Object.assign(new Error("expired"), { expired: true });
    if (res.status !== 206) throw new Error(`HTTP ${res.status}`);
    const buf = Buffer.from(await res.arrayBuffer());
    if (buf.length !== end - start) throw new Error(`short read ${buf.length} of ${end - start}`);
    return buf;
  } catch (e) {
    if (attempt >= 12) throw e;
    log(`range ${start}-${end}: ${e.message}; retry ${attempt + 1}`);
    if (e.expired) Object.assign(src, await signed(src.resolve));
    await sleep(Math.min(60000, 1000 * 2 ** attempt));
    return range(src, start, end, attempt + 1);
  }
}

let fetchedBytes = 0;
for (const url of positionals) {
  const name = url.split("/").slice(-2).join("-");
  const dest = join(values["out-dir"], name);
  const localSize = () => (existsSync(dest) ? statSync(dest).size : null);
  // Complete only with the shard itself there at its recorded size: a deleted shard with a stale .done is fetched again.
  if (shardComplete(existsSync(`${dest}.done`) ? readFileSync(`${dest}.done`, "utf8") : null, columns, localSize())) {
    log(`${name}: already complete`);
    continue;
  }
  rmSync(`${dest}.done`, { force: true });
  const src = { resolve: url, ...(await signed(url)) };
  // Finished ranges count only for the same remote file (size and ETag) and a local shard at that size: a shard
  // deleted, or changed upstream, starts over.
  const doneFile = `${dest}.ranges`;
  const sourceFile = `${dest}.source`;
  if (!keepRanges(existsSync(sourceFile) ? readFileSync(sourceFile, "utf8") : null, src, localSize())) rmSync(doneFile, { force: true });
  writeFileSync(sourceFile, sourceIdentity(src.size, src.etag));
  const fd = openSync(dest, existsSync(dest) ? "r+" : "w+");
  ftruncateSync(fd, src.size); // sparse: no blocks until written
  // The footer: the last 8 bytes give its length.
  const tail = await range(src, src.size - 8, src.size);
  const footerLen = tail.readUInt32LE(0);
  const footer = await range(src, src.size - 8 - footerLen, src.size);
  writeSync(fd, footer, 0, footer.length, src.size - 8 - footerLen);
  const ab = footer.buffer.slice(footer.byteOffset, footer.byteOffset + footer.length);
  const md = await parquetMetadataAsync({ byteLength: footer.length, slice: (s, e) => Promise.resolve(ab.slice(s, e)) });
  const ranges = columnRanges(md, columns);
  const done = new Set(existsSync(doneFile) ? readFileSync(doneFile, "utf8").split("\n").filter(Boolean) : []);
  const todo = ranges.filter(([s, e]) => !done.has(`${s}-${e}`));
  const total = ranges.reduce((a, [s, e]) => a + e - s, 0);
  log(`${name}: ${ranges.length} ranges, ${(total / 1e9).toFixed(2)} GB of ${(src.size / 1e9).toFixed(2)} GB; ${todo.length} to fetch`);
  let next = 0;
  let got = 0;
  const t0 = Date.now();
  await Promise.all(Array.from({ length: parallel }, async () => {
    while (next < todo.length) {
      const [s, e] = todo[next++];
      const buf = await range(src, s, e);
      writeSync(fd, buf, 0, buf.length, s);
      appendFileSync(doneFile, `${s}-${e}\n`);
      got += buf.length;
      fetchedBytes += buf.length;
      if (Math.floor(got / 5e8) > Math.floor((got - buf.length) / 5e8)) {
        log(`${name}: ${(got / 1e9).toFixed(2)} GB (${(got / 1e6 / ((Date.now() - t0) / 1000)).toFixed(0)} MB/s); run total ${(fetchedBytes / 1e9).toFixed(2)} GB`);
      }
    }
  }));
  closeSync(fd);
  writeFileSync(`${dest}.done`, doneMarker(columns, src.size));
  log(`${name}: complete`);
}
log(`fetched ${(fetchedBytes / 1e9).toFixed(2)} GB in this run`);
