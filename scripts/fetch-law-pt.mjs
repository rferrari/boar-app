#!/usr/bin/env node
// Fetches the Portuguese Law & citizenship pack's law texts from each country's free official source into JSONL shards
// for build-wiki-pack.mjs (one document per Título/Capítulo; source "lawtext") and a manifest. Build time only; see
// docs/KNOWLEDGE_PACKS.md ("Topic packs"). Law texts are excluded from copyright in each country's law (Brazil Lei
// 9.610/98 art. 8º IV; Portugal CDADC art. 8; Moçambique Lei 9/2022 art. 7 n.º 1 a); Timor-Leste Lei 14/2022 art. 15
// n.º 1 e)). Only the official text is taken: never annotated or privately compiled editions, no editorial notes.
//
//   node scripts/fetch-law-pt.mjs scripts/packs/topics/sources/law-pt.json ~/.cache/boar-topic-packs/sources/law-pt [country…]
//
// Spec: [{ country, code, license, snapshot?, laws: [{ name, url, format: "html"|"pdf", encoding?, splitLevel? }] }]
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { appendFileSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { curlOnce } from "./lib/download.mjs";
import { lawDocuments, lawParagraphs, pdfLawLines } from "./lib/law-text.mjs";

const [specPath, out, ...only] = process.argv.slice(2);
if (!specPath || !out) {
  console.log("usage: fetch-law-pt.mjs SPEC.json OUTDIR [country …]");
  process.exit(1);
}
const log = (m) => console.log(`[${new Date().toISOString().slice(11, 19)}] ${m}`);
const spec = JSON.parse(readFileSync(specPath, "utf8"));
mkdirSync(join(out, "raw"), { recursive: true });
const UA = "Mozilla/5.0 (X11; Linux x86_64) BOAR-pack-builder/0.1";
const today = new Date().toISOString().slice(0, 10);

// Cached per URL (not per position in the spec, so adding or reordering a law never reuses another law's file), and
// written atomically, so a failed transfer is downloaded again on the next run.
function download(url, file) {
  return readFileSync(curlOnce(url, file, ["--retry-delay", "5", "-A", UA]));
}
const urlKey = (url) => createHash("sha256").update(url).digest("hex").slice(0, 16);

let id = 0;
for (const c of spec) {
  if (only.length && !only.includes(c.code)) continue;
  const shard = join(out, `law-${c.code}.jsonl`);
  rmSync(shard, { force: true });
  let n = 0;
  for (const law of c.laws) {
    const file = join(out, "raw", `${c.code}-${urlKey(law.url)}.${law.format === "pdf" ? "pdf" : "html"}`);
    let lines;
    try {
      const raw = download(law.url, file);
      if (law.format === "pdf") {
        let raw = execFileSync("pdftotext", ["-enc", "UTF-8", file, "-"], { maxBuffer: 1 << 30 }).toString("utf8").replace(/\f/g, "\n").split("\n");
        // A gazette issue holds several acts: "from" (regex, its "fromNth" match, default the last) starts the law's own
        // text, "until" (regex) is the next act's heading.
        if (law.fromRe) {
          const hits = raw.map((l, i) => (new RegExp(law.fromRe, "i").test(l.trim()) ? i : -1)).filter((i) => i >= 0);
          const at = law.fromNth ? hits[law.fromNth - 1] : hits.at(-1);
          if (at === undefined) throw new Error(`no "${law.fromRe}" in ${law.url}`);
          raw = raw.slice(at);
        }
        if (law.untilRe) {
          const end = raw.findIndex((l, i) => i > 0 && new RegExp(law.untilRe).test(l.trim()));
          if (end > 0) raw = raw.slice(0, end);
        }
        lines = pdfLawLines(raw.join("\n"));
      }
      else {
        const enc = law.encoding ?? (raw[0] === 0xff && raw[1] === 0xfe ? "utf-16le" : raw[0] === 0xfe && raw[1] === 0xff ? "utf-16be"
          : /charset=["']?utf-8/i.test(raw.subarray(0, 3000).toString("latin1")) ? "utf-8" : "windows-1252");
        lines = lawParagraphs(new TextDecoder(enc).decode(raw));
      }
    } catch (e) {
      log(`skip ${c.code} ${law.name}: ${e.message.split("\n")[0]}`);
      continue;
    }
    if (law.from) {
      const at = lines.findIndex((l) => l.startsWith(law.from));
      if (at > 0) lines = lines.slice(at);
    }
    if (law.until && law.format !== "pdf") {
      const end = lines.findIndex((l, i) => i > 0 && l.includes(law.until));
      if (end > 0) lines = lines.slice(0, end);
    }
    const docs = lawDocuments(lines, { law: law.name, splitLevel: law.splitLevel ?? 4, maxChars: law.maxChars ?? 12000 });
    for (const d of docs) {
      if (d.text.length < 200) continue;
      appendFileSync(shard, `${JSON.stringify({
        page_id: 11e9 + c.id * 1e6 + ++id, title: d.title, text: `# ${d.title}\n\n${d.text}`, source: "lawtext", url: law.url,
        license: c.license, country: c.country, snapshot: c.snapshot ?? today,
      })}\n`);
      n++;
    }
    log(`${c.code} ${law.name}: ${docs.length} parts, ${lines.join("\n").length} chars`);
  }
  log(`${c.country}: ${n} documents`);
}

const all = readdirSync(out)
  .filter((f) => f.endsWith(".jsonl"))
  .flatMap((f) => readFileSync(join(out, f), "utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l)))
  .map((d) => ({ source: d.source, title: d.title, url: d.url, license: d.license, country: d.country, snapshot: d.snapshot, chars: d.text.length }));
writeFileSync(join(out, "manifest.json"), `${JSON.stringify(all, null, 1)}\n`);
log(`manifest: ${all.length} documents`);
