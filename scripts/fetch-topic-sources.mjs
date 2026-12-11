#!/usr/bin/env node
// Fetches a topic pack's non-Wikipedia sources into JSONL shards for build-wiki-pack.mjs (one document per line:
// page_id, title, text, source, url, license) and a manifest of every document. Build time only; see
// docs/KNOWLEDGE_PACKS.md ("Topic packs"). Only sources whose licence allows redistribution; each job names it.
//
//   node scripts/fetch-topic-sources.mjs scripts/packs/topics/sources/history-en.json ~/.cache/boar-topic-packs/sources/history-en
//
// The spec (JSON) is a list of jobs:
//   { "type": "mediawiki", "shard": "wikisource", "api": "https://en.wikisource.org/w/api.php", "source": "wikisource",
//     "license": "Public domain", "titles": [...], "prefixes": [...], "categories": [...], "depth": 1, "minChars": 300,
//     "maxDocs": 0, "label": "Wikisource" }
//   { "type": "factbook", "shard": "factbook" }   the CIA World Factbook (archived; public domain) from factbook/factbook.json
//   { "type": "repo", "shard": "eips", "repo": "ethereum/EIPs", "commit": "<sha>", "paths": ["EIPS"], "kind": "EIP", "source": "eips" }
//     a specification repository at a pinned commit, each file kept only under its own allowed licence (see repo())
// Each job rewrites its own shard, so one can be fetched again on its own (extra arguments: the shard names to fetch).
import { appendFileSync, existsSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { join } from "node:path";
import { curlOnce } from "./lib/download.mjs";
import { categoryPages, get, prefixPages, wikiText, wikitexts } from "./lib/mediawiki.mjs";
import { htmlToText } from "./lib/prep-lib.mjs";
import { bipDocument, eipDocument, ethOrgDocument } from "./lib/repo-docs.mjs";
import { createHash } from "node:crypto";

const [specPath, out, ...only] = process.argv.slice(2);
if (!specPath || !out) {
  console.log("usage: fetch-topic-sources.mjs SPEC.json OUTDIR [shard ...]");
  process.exit(1);
}
const jobs = JSON.parse(readFileSync(specPath, "utf8"));
mkdirSync(out, { recursive: true });
const log = (m) => console.log(`[${new Date().toISOString().slice(11, 19)}] ${m}`);
// Page-id ranges per source, so documents of different sources never share an id (the builder dedupes by source:id).
const CODE = { enwikivoyage: 1, enwikibooks: 2, appropedia: 3, usgov: 4, wikisource: 10, lawtext: 11, reference: 12, eips: 5, ethereumorg: 7, bips: 8 };

const emit = (shard, doc) => appendFileSync(join(out, `${shard}.jsonl`), `${JSON.stringify(doc)}\n`);

async function mediawiki(job) {
  let titles = [...(job.titles ?? [])];
  if (job.prefixes?.length) titles.push(...(await prefixPages(job.api, job.prefixes)));
  if (job.categories?.length) {
    // categoryPages() names categories "Category:…"; other languages accept the English namespace name too.
    titles.push(...(await categoryPages(job.api, job.categories, job.depth ?? 1)));
  }
  titles = [...new Set(titles)].filter((t) => !job.exclude?.some((x) => t.startsWith(x)));
  log(`${job.shard}: ${titles.length} titles`);
  const seen = new Set();
  let n = 0;
  // "rendered": the page as the wiki shows it (Wikisource transcludes scanned pages, so its wikitext is often only a tag)
  const pages = job.rendered ? renderedPages(job.api, titles) : wikitexts(job.api, titles);
  for await (const p of pages) {
    if (seen.has(p.id)) continue;
    seen.add(p.id);
    if (/^#(REDIRECT|REDIRECIONAMENTO)/i.test(p.wikitext)) continue;
    const display = job.stripPrefix ? p.title.replace(new RegExp(`^${job.stripPrefix}`), "") : p.title;
    const text = p.text ? `# ${display}\n\n${p.text}` : wikiText(display, p.wikitext);
    if (text.length < (job.minChars ?? 300)) continue;
    emit(job.shard, {
      page_id: (CODE[job.source] ?? 12) * 1e9 + (job.idOffset ?? 0) + p.id, title: display, text, source: job.source, url: p.url,
      license: job.license, aliases: p.aliases,
    });
    if (++n === job.maxDocs) break;
  }
  log(`${job.shard}: ${n} documents`);
}

async function* renderedPages(api, titles) {
  for (const t of titles) {
    const q = new URLSearchParams({ action: "parse", format: "json", formatversion: "2", page: t, redirects: "1", prop: "text|revid", disableeditsection: "1", disabletoc: "1" });
    let j;
    try { j = await get(`${api}?${q}`); } catch { continue; }
    if (!j.parse) continue;
    const html = j.parse.text
      // Wikisource's header box, navigation and footnote markers aren't the work.
      .replace(/<div[^>]*(id|class)="[^"]*(headertemplate|ws-noexport|wst-header|noprint|licenseContainer)[^"]*"[\s\S]*?<\/div>\s*<\/div>/gi, " ")
      .replace(/<sup[^>]*class="reference"[\s\S]*?<\/sup>/gi, "")
      .replace(/<span[^>]*class="pagenum[^"]*"[\s\S]*?<\/span>/gi, "");
    const { text } = htmlToText(`<main>${html}</main>`);
    const host = api.replace(/\/w\/api\.php$/, "");
    yield { id: j.parse.pageid, title: j.parse.title, url: `${host}/wiki/${encodeURIComponent(j.parse.title.replace(/ /g, "_"))}`, text: text.replace(/\[edit\]/g, ""), wikitext: "", aliases: t !== j.parse.title ? [t] : [] };
    await new Promise((r) => setTimeout(r, 300));
  }
}

// The World Factbook stopped in February 2026; factbook/factbook.json keeps its last edition (text: US government work,
// public domain; the repo's own work: CC0). One document per country: its fields as "Field: value" paragraphs.
const FACTBOOK_REGIONS = ["africa", "antarctica", "australia-oceania", "central-america-n-caribbean", "central-asia", "east-n-southeast-asia",
  "europe", "middle-east", "north-america", "oceans", "south-america", "south-asia", "world"];
function factbookText(node, depth = 2) {
  const parts = [];
  for (const [k, v] of Object.entries(node ?? {})) {
    if (v && typeof v === "object" && "text" in v && Object.keys(v).length === 1) parts.push(`${k}: ${clean(v.text)}`);
    else if (v && typeof v === "object") {
      const inner = factbookText(v, depth + 1);
      if (!inner) continue;
      if (depth <= 3 && Object.values(v).some((x) => x && typeof x === "object" && !("text" in x && Object.keys(x).length === 1))) parts.push(`${"#".repeat(depth)} ${k}\n\n${inner}`);
      else parts.push(depth <= 3 ? `${"#".repeat(depth)} ${k}\n\n${inner}` : `${k}: ${inner.replace(/\n+/g, "; ")}`);
    } else if (typeof v === "string" && v.trim()) parts.push(`${k}: ${clean(v)}`);
  }
  return parts.join("\n\n");
}
const clean = (s) => String(s).replace(/<[^>]+>/g, " ").replace(/&nbsp;/g, " ").replace(/&amp;/g, "&").replace(/[ \t]+/g, " ").trim();

async function factbook(job) {
  const tree = await get("https://api.github.com/repos/factbook/factbook.json/git/trees/master?recursive=1");
  const files = tree.tree.map((t) => t.path).filter((p) => FACTBOOK_REGIONS.some((r) => p.startsWith(`${r}/`)) && p.endsWith(".json"));
  let n = 0;
  for (const [i, path] of files.entries()) {
    const raw = await get(`https://raw.githubusercontent.com/factbook/factbook.json/master/${path}`, { json: false });
    const d = JSON.parse(raw);
    const name = d.Government?.["Country name"]?.["conventional short form"]?.text;
    const title = name && name !== "none" ? name : (d.Government?.["Country name"]?.["conventional long form"]?.text ?? path.split("/").pop().replace(".json", ""));
    const body = factbookText(d);
    if (body.length < 300) continue;
    const code = path.split("/").pop().replace(".json", "");
    emit(job.shard, {
      page_id: CODE.usgov * 1e9 + 800000000 + i, title: `${clean(title)} (World Factbook)`, text: `# ${clean(title)} (World Factbook)\n\n${body}`,
      source: "usgov", url: `https://github.com/factbook/factbook.json/blob/master/${path}`,
      license: "Public domain (CIA World Factbook, US government work; last edition, archived)", aliases: [`${clean(title)} factbook`], code,
    });
    n++;
  }
  log(`${job.shard}: ${n} countries`);
}

// A public-domain manual or report as a PDF, cut at its chapters: { type: "pdf", url, title, split (regex source),
// source, license }. The PDF is kept in OUTDIR/pdf/ and read with poppler's pdftotext.
async function pdf(job) {
  const dir = join(out, "pdf");
  mkdirSync(dir, { recursive: true });
  const file = join(dir, job.url.split("/").pop().replace(/[^\w.-]/g, "_"));
  curlOnce(job.url, file, ["-A", "Mozilla/5.0 (X11; Linux x86_64) pack-builder"]);
  const raw = execFileSync("pdftotext", ["-enc", "UTF-8", file, "-"], { maxBuffer: 1 << 30 }).toString("utf8");
  const text = raw.replace(/\f/g, "\n").replace(/[ \t]+\n/g, "\n").replace(/\n{3,}/g, "\n\n");
  // Table-of-contents pages (dot leaders) are dropped; the length floor is applied after the merge below, so a
  // chapter's short pages (often its last) stay in it.
  const pages = text.split(new RegExp(job.split, "m")).map((t) => t.trim()).filter((t) => t && !/\.{8,}/.test(t.slice(0, 400)));
  // Running page headers repeat the chapter line on every page: pages of one chapter are joined into one document,
  // titled from its first page, without the running headers, footers and bullet glyphs.
  let chapters = [];
  for (const t of pages) {
    const key = t.split("\n")[0].trim();
    const body = t.replace(/^Chapter \d+\s*\n/, "");
    // A stray short page (a figure, a blank page) between two pages of one chapter doesn't split it.
    if (chapters.length > 1 && chapters.at(-2).key === key && chapters.at(-1).body.length <= 1500) chapters.pop();
    if (chapters.length && chapters.at(-1).key === key) chapters.at(-1).body += `\n\n${body}`;
    else chapters.push({ key, body, head: `${key} ${body.split("\n").find((l) => l.trim())?.trim() ?? ""}` });
  }
  chapters = chapters.filter((c) => c.body.length > 1500);
  const noise = new RegExp(job.noise ?? "^$", "gm");
  const parts = chapters.map((c) => ({ head: c.head, t: c.body.replace(noise, "").replace(/^\s*[z•]\s*$/gm, "").replace(/^[z•] (?=\S)/gm, "- ").replace(/\n{3,}/g, "\n\n").trim() }));
  parts.forEach(({ head: h, t }, i) => {
    const head = h.replace(/\s+/g, " ").slice(0, 90).trim();
    emit(job.shard, { page_id: (CODE[job.source] ?? 12) * 1e9 + (job.idOffset ?? 900000000) + i, title: `${job.title}: ${head}`,
      text: `# ${job.title}: ${head}\n\n${t}`, source: job.source, url: job.url, license: job.license });
  });
  log(`${job.shard}: ${parts.length} parts`);
}

// An OpenStax book from its GitHub repo (openstax/osbooks-*): { type: "openstax", repo, book }. Kept only when the
// collection's own licence is CC BY 4.0 (most current OpenStax editions are CC BY-NC-SA and are refused here).
// One document per module (section), in the book's order, titled "<book>: <chapter> – <section>"; teacher notes,
// figures and MathML markup are dropped (formula text stays as plain characters).
async function openstax(job) {
  const dir = join(out, "raw", job.repo);
  mkdirSync(dir, { recursive: true });
  const tgz = join(out, "raw", `${job.repo}.tgz`);
  curlOnce(`https://codeload.github.com/openstax/${job.repo}/tar.gz/refs/heads/main`, tgz);
  execFileSync("tar", ["xzf", tgz, "-C", dir, "--strip-components=1", "--wildcards", "*.collection.xml", "*.cnxml"]);
  const cols = readdirSync(join(dir, "collections")).filter((f) => f.endsWith(".collection.xml"));
  const unxml = (x) => x.replace(/<[^>]+>/g, " ").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&").replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(Number(n))).replace(/\s+/g, " ").trim();
  let n = 0;
  for (const cf of cols) {
    const col = readFileSync(join(dir, "collections", cf), "utf8");
    const license = col.match(/<md:license url="([^"]+)"/)?.[1] ?? "";
    const book = unxml(col.match(/<md:title>([\s\S]*?)<\/md:title>/)?.[1] ?? job.book);
    if (!/creativecommons\.org\/licenses\/by\/4\.0/.test(license)) {
      log(`${job.repo}/${cf}: licence ${license || "unknown"}: not CC BY 4.0, left out`);
      continue;
    }
    // Walk the collection: chapter titles (subcollections) and module ids in order.
    let chapter = "";
    for (const m of col.matchAll(/<md:title>([\s\S]*?)<\/md:title>|<col:module document="(m\d+)"\/>/g)) {
      if (m[1] !== undefined) { chapter = unxml(m[1]); continue; }
      const file = join(dir, "modules", m[2], "index.cnxml");
      if (!existsSync(file)) continue;
      const x = readFileSync(file, "utf8");
      const title = unxml(x.match(/<title>([\s\S]*?)<\/title>/)?.[1] ?? m[2]);
      let body = x.slice(x.indexOf("<content>"))
        .replace(/<note[^>]*class="[^"]*os-teacher[^"]*"[\s\S]*?<\/note>/g, " ")
        .replace(/<(figure|media|image)\b[\s\S]*?<\/\1>/g, " ")
        .replace(/<m:annotation[\s\S]*?<\/m:annotation>/g, " ")
        .replace(/<m:math[\s\S]*?<\/m:math>/g, (mm) => ` ${unxml(mm).replace(/\s+/g, "")} `)
        .replace(/<title>([\s\S]*?)<\/title>/g, (_, t) => `\n\n## ${unxml(t)}\n\n`)
        .replace(/<(para|item|entry|row|equation)\b[^>]*>/g, "\n\n")
        .replace(/<\/(para|item|row|list|table|section|note|example|exercise|problem|solution)>/g, "\n\n");
      body = body.split(/\n\n+/).map((t) => (t.startsWith("## ") ? t.trim() : unxml(t))).filter((t) => t && t !== "##").join("\n\n").replace(/(## [^\n]*\n\n)+(?=## )/g, "");
      const full = `${book}: ${chapter && chapter !== book ? `${chapter} – ` : ""}${title}`;
      if (body.length < 300) continue;
      emit(job.shard, { page_id: CODE.reference * 1e9 + (job.idOffset ?? 0) + Number(m[2].slice(1)), title: full, text: `# ${full}\n\n${body}`, source: "reference",
        url: `https://github.com/openstax/${job.repo}/blob/main/modules/${m[2]}/index.cnxml`, license: `CC BY 4.0 (${book}, OpenStax, Rice University; ${license}). Changes: converted to plain text, figures and teacher notes left out` });
      n++;
    }
  }
  log(`${job.shard}: ${n} sections`);
}

// A specification repository at a pinned commit: { type: "repo", repo: "ethereum/EIPs", commit, paths: ["EIPS"],
// kind: "EIP" | "ERC" | "BIP" | "ethorg", source, idOffset? }. Only [paths] are checked out (a sparse, blob-filtered
// fetch). Each file's own licence decides (lib/repo-docs.mjs): EIPs and ERCs need the CC0 waiver, BIPs a licence from
// BIP 2's lists that allows redistribution here, ethereum.org pages are MIT (English pages only, translations left out).
async function repo(job) {
  if (!/^[0-9a-f]{40}$/.test(job.commit ?? "")) throw new Error(`${job.shard}: commit must be a full SHA`);
  const dir = join(out, "repos", job.repo.replace("/", "__"));
  const git = (...a) => execFileSync("git", ["-C", dir, ...a], { stdio: ["ignore", "pipe", "inherit"], maxBuffer: 1 << 28 }).toString(); // ls-files of a big tree passes 1 MiB
  if (!existsSync(join(dir, ".git"))) {
    mkdirSync(dir, { recursive: true });
    git("init", "-q");
    git("remote", "add", "origin", `https://github.com/${job.repo}.git`);
  }
  // [sparse]: the checkout patterns when [paths] alone would fetch too much (ethereum.org's translations).
  git("sparse-checkout", "set", "--no-cone", ...(job.sparse ?? job.paths.map((p) => `/${p}/`)));
  git("fetch", "-q", "--depth", "1", "--filter=blob:none", "origin", job.commit);
  git("checkout", "-q", "--force", job.commit);
  const files = git("ls-files", ...job.paths).split("\n").filter((f) => /\.(md|mediawiki)$/.test(f) && !/\/translations\//.test(f));
  let n = 0, refused = 0;
  for (const f of files) {
    // ls-files lists the whole tree; files outside the sparse patterns aren't on disk.
    if (!existsSync(join(dir, f))) continue;
    const src = readFileSync(join(dir, f), "utf8");
    const url = `https://github.com/${job.repo}/blob/${job.commit}/${f}`;
    const d = job.kind === "BIP" ? (/\/bip-\d+\.(mediawiki|md)$|^bip-\d+\.(mediawiki|md)$/.test(f) ? bipDocument(src, { url }) : undefined)
      : job.kind === "ethorg" ? ethOrgDocument(src, { url })
      : eipDocument(src, { kind: job.kind, url });
    if (d === undefined) continue;
    if (!d || d.text.length < (job.minChars ?? 400)) { refused++; continue; }
    const local = d.number ?? (parseInt(createHash("sha256").update(f).digest("hex").slice(0, 8), 16) % 400000000);
    emit(job.shard, { page_id: CODE[job.source] * 1e9 + (job.idOffset ?? 0) + local, title: d.title, text: d.text, source: job.source,
      url: d.url, license: d.license });
    n++;
  }
  log(`${job.shard}: ${n} documents, ${refused} refused (licence, or too short), ${job.repo}@${job.commit.slice(0, 12)}`);
}

for (const job of jobs) {
  if (only.length && !only.includes(job.shard)) continue;
  rmSync(join(out, `${job.shard}.jsonl`), { force: true });
  if (job.type === "mediawiki") await mediawiki(job);
  else if (job.type === "factbook") await factbook(job);
  else if (job.type === "pdf") await pdf(job);
  else if (job.type === "openstax") await openstax(job);
  else if (job.type === "repo") await repo(job);
  else throw new Error(`unknown job type ${job.type}`);
}

// The manifest lists every document of every shard in the directory (not only this run's).
const all = readdirSync(out)
  .filter((f) => f.endsWith(".jsonl"))
  .flatMap((f) => readFileSync(join(out, f), "utf8").split("\n").filter(Boolean).map((l) => JSON.parse(l)))
  .map((d) => ({ source: d.source, title: d.title, url: d.url, license: d.license, chars: d.text.length }));
writeFileSync(join(out, "manifest.json"), `${JSON.stringify(all, null, 1)}\n`);
log(`manifest: ${all.length} documents`);
if (!existsSync(join(out, "manifest.json"))) process.exit(1);
