#!/usr/bin/env node
// The article list of a topic pack (build-wiki-pack.mjs --select), from a spec: Vital Articles subpages, category walks
// (article or WikiProject talk-page categories) and title lists, each kept by pageviews and split against the
// Encyclopedia core: an article the core holds contributes only its remainder (the text past the core's cap), one the
// core doesn't hold comes in from its start. Build time only; see docs/KNOWLEDGE_PACKS.md ("Topic packs").
//
//   node scripts/topic-pack-titles.mjs --spec scripts/packs/topics/history-en.json --core en-select.tsv \
//        --views en-dump-views.tsv --out lists/topic-history-en.tsv
//
// --views: page_id<TAB>title<TAB>views (core-pack-titles.mjs's dump views; it maps titles to page ids too).
// The spec (JSON): { lang, coreSkip, groups: [ { label, vital?: [page…], categories?: [ "Name | depth" …], talk?: bool,
//   titles?: [title…], minViews?: n, core?: "remainder" | "skip", new?: bool, cap?: n, remainderCap?: n, max?: n,
//   noLivingPoliticians?: bool } ] }
// Output TSV: page_id, title, group label, skip, cap (build-wiki-pack.mjs reads columns 4 and 5). The first group that
// lists an article wins. A JSON summary goes next to it.
import { createReadStream, existsSync, readFileSync, writeFileSync } from "node:fs";
import { createInterface } from "node:readline";
import { createGunzip } from "node:zlib";
import { parseLanglinkRows } from "./lib/wiki-pack-lib.mjs";
import { dirname, join } from "node:path";
import { parseArgs } from "node:util";
import { keepCategoryTitle } from "./lib/knowledge-pack-lib.mjs";
import { get, livingPoliticians } from "./lib/mediawiki.mjs";

/** [s] without tags; repeated until nothing changes, so a tag split by another ("<scr<b>ipt>") goes too. */
function stripTags(s) {
  let prev;
  do { prev = s; s = s.replace(/<[^<>]*>/g, ""); } while (s !== prev);
  return s.replace(/[<>]/g, "");
}

const log = (m) => console.log(`[${new Date().toISOString().slice(11, 19)}] ${m}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const CATEGORY_NS = { pt: "Categoria", en: "Category" };

const { values: o } = parseArgs({
  options: { spec: { type: "string" }, core: { type: "string" }, views: { type: "string" }, out: { type: "string" }, cache: { type: "string" }, lists: { type: "string" }, langlinks: { type: "string" } },
});
if (!o.spec || !o.core || !o.views || !o.out) {
  console.log("usage: topic-pack-titles.mjs --spec SPEC.json --core CORE-select.tsv --views DUMP-views.tsv --out OUT.tsv");
  process.exit(1);
}
const spec = JSON.parse(readFileSync(o.spec, "utf8"));
const api = `https://${spec.lang}.wikipedia.org/w/api.php`;
const API = api;
const EN_API = "https://en.wikipedia.org/w/api.php";
const cacheFile = o.cache ?? `${o.out}.walk.json`;
const walkCache = existsSync(cacheFile) ? JSON.parse(readFileSync(cacheFile, "utf8")) : {};
const saveCache = () => writeFileSync(cacheFile, JSON.stringify(walkCache));

async function vitalTitles(page, api = API) {
  const key = `vital:${api === API ? "" : "en:"}${page}`;
  if (walkCache[key]) return walkCache[key];
  const out = [];
  if (page.includes("#")) {
    // "Page#Section": only the links under that heading (and its subsections).
    const [name, section] = page.split("#");
    const q = (extra) => new URLSearchParams({ action: "parse", format: "json", formatversion: "2", page: name, redirects: "1", ...extra });
    const secs = (await get(`${api}?${q({ prop: "sections" })}`)).parse?.sections ?? [];
    const sec = secs.find((x) => stripTags(x.line).trim() === section);
    if (!sec) throw new Error(`no section "${section}" in ${name}`);
    const links = (await get(`${api}?${q({ prop: "links", section: sec.index })}`)).parse?.links ?? [];
    for (const l of links) if (l.ns === 0 && l.exists) out.push(l.title);
    walkCache[key] = out;
    saveCache();
    return out;
  }
  let cont = {};
  do {
    const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", prop: "links", redirects: "1", titles: page, plnamespace: "0", pllimit: "max", ...cont });
    const j = await get(`${api}?${q}`);
    for (const p of j.query?.pages ?? []) for (const l of p.links ?? []) out.push(l.title);
    cont = j.continue ?? null;
    await sleep(200);
  } while (cont);
  walkCache[key] = out;
  saveCache();
  return out;
}

/** Subpages of a page ("Wikipedia:Vital articles/Level/5/People/" → every People list). */
async function subpages(prefix) {
  const [nsName, rest] = prefix.split(/:(.*)/s);
  const ns = { Wikipedia: 4, "Wikipédia": 4 }[nsName] ?? 0;
  const out = [];
  let cont = {};
  do {
    const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", list: "allpages", apnamespace: String(ns), apprefix: rest, aplimit: "500", ...cont });
    const j = await get(`${api}?${q}`);
    out.push(...j.query.allpages.map((p) => p.title));
    cont = j.continue ?? null;
  } while (cont);
  return out;
}

async function categoryMembers(category, talk) {
  const key = `cat:${talk ? 1 : 0}:${category}`;
  if (walkCache[key]) return walkCache[key];
  const pages = [], subcats = [];
  let cont = {};
  do {
    const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", list: "categorymembers", cmtitle: `${CATEGORY_NS[spec.lang]}:${category}`,
      cmtype: "page|subcat", cmlimit: "500", ...cont });
    const j = await get(`${api}?${q}`);
    for (const m of j.query?.categorymembers ?? []) {
      if (m.ns === 14) subcats.push(m.title.replace(/^[^:]+:/, ""));
      else if (!talk && m.ns === 0) pages.push(m.title);
      else if (talk && m.ns === 1) pages.push(m.title.replace(/^[^:]+:/, ""));
    }
    cont = j.continue ?? null;
    await sleep(150);
  } while (cont);
  walkCache[key] = { pages, subcats };
  return walkCache[key];
}

async function walk(line, talk, defaultDepth) {
  const [name, d] = line.split("|").map((s) => s.trim());
  const depth = d === undefined ? defaultDepth : Number(d);
  const found = [];
  const seen = new Set([name]);
  let level = [name];
  for (let i = 0; i <= depth && level.length; i++) {
    const next = [];
    for (const c of level) {
      const m = await categoryMembers(c, talk);
      found.push(...m.pages);
      if (i < depth) for (const s of m.subcats) if (!seen.has(s)) (seen.add(s), next.push(s));
    }
    level = next;
  }
  saveCache();
  return found.filter((t) => keepCategoryTitle(t));
}

// page ids and 2-day views by title; the core's page ids
const byTitle = new Map();
const views = new Map();
for (const l of readFileSync(o.views, "utf8").split("\n")) {
  const [id, t, v] = l.split("\t");
  if (!t) continue;
  const pid = Number(id);
  if (!byTitle.has(t) || (views.get(byTitle.get(t)) ?? 0) < Number(v)) byTitle.set(t, pid);
  views.set(pid, Number(v));
}
const core = new Set(readFileSync(o.core, "utf8").split("\n").map((l) => Number(l.split("\t")[0])).filter((n) => n > 0));
// Titles the views file doesn't know (a redirect, a page nobody opened in those days): resolved through the API.
async function resolve(titles) {
  const ids = new Map();
  const missing = [];
  for (const t of titles) (byTitle.has(t) ? ids.set(t, byTitle.get(t)) : missing.push(t));
  for (let i = 0; i < missing.length; i += 50) {
    const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", redirects: "1", titles: missing.slice(i, i + 50).join("|") });
    const j = await get(`${api}?${q}`);
    const to = new Map();
    for (const r of [...(j.query?.normalized ?? []), ...(j.query?.redirects ?? [])]) to.set(r.from, r.to);
    const pid = new Map((j.query?.pages ?? []).filter((p) => p.pageid).map((p) => [p.title, p.pageid]));
    for (const t of missing.slice(i, i + 50)) {
      let x = t;
      for (let k = 0; k < 3 && to.has(x); k++) x = to.get(x);
      if (pid.has(x)) ids.set(t, pid.get(x));
    }
    await sleep(200);
  }
  return ids;
}

let ptMap = null;
async function ptOfEn() {
  if (ptMap) return ptMap;
  if (!o.langlinks) throw new Error("enVital needs --langlinks (this Wikipedia's langlinks.sql.gz)");
  ptMap = new Map();
  const lines = createInterface({ input: createReadStream(o.langlinks).pipe(createGunzip()), crlfDelay: Infinity });
  for await (const line of lines) for (const [from, en] of parseLanglinkRows(line, "en")) ptMap.set(en, from);
  log(`langlinks: ${ptMap.size} articles with an English link`);
  return ptMap;
}

const rows = new Map(); // page_id → [title, label, skip, cap]
const summary = { spec: o.spec, groups: [] };
for (const g of spec.groups) {
  let titles = [...(g.titles ?? [])];
  // titlesFile: one title per line, relative to the spec's folder or to --lists
  if (g.titlesFile) titles.push(...readFileSync(join(o.lists ?? dirname(o.spec), g.titlesFile), "utf8").split("\n").map((t) => t.trim()).filter(Boolean));
  for (const p of g.vital ?? []) {
    const pages = p.endsWith("/") ? await subpages(p) : [p];
    for (const page of pages) titles.push(...(await vitalTitles(page)));
  }
  // enVital: English Vital Articles pages, mapped to this Wikipedia's articles through its interlanguage links (--langlinks).
  const viaLinks = new Map();
  for (const p of g.enVital ?? []) {
    const pt = await ptOfEn();
    for (const t of await vitalTitles(p, EN_API)) if (pt.has(t)) viaLinks.set(pt.get(t), t);
  }
  for (const c of g.categories ?? []) titles.push(...(await walk(c, Boolean(g.talk), g.depth ?? 1)));
  titles = [...new Set(titles)];
  const ids = await resolve(titles);
  const titleOf = new Map([...byTitle].map(([t, id]) => [id, t]));
  for (const [id] of viaLinks) ids.set(titleOf.get(id) ?? `#${id}`, id);
  let cands = [...ids].map(([t, id]) => ({ t, id, v: views.get(id) ?? 0, inCore: core.has(id) }));
  cands = cands.filter((c) => c.v >= (g.minViews ?? 0));
  if (g.core === "skip") cands = cands.filter((c) => !c.inCore);
  if (g.new === false) cands = cands.filter((c) => c.inCore);
  cands.sort((a, b) => b.v - a.v);
  if (g.max) cands = cands.slice(0, g.max);
  if (g.noLivingPoliticians) {
    const dropped = await livingPoliticians(api, cands.map((c) => c.t));
    cands = cands.filter((c) => !dropped.has(c.t));
  }
  let added = 0, rem = 0;
  for (const c of cands) {
    if (rows.has(c.id)) continue;
    const skip = c.inCore ? spec.coreSkip : 0;
    const cap = c.inCore ? (g.remainderCap ?? 16000) : (g.cap ?? 8000);
    rows.set(c.id, [c.t, g.label, skip, cap]);
    added++;
    if (c.inCore) rem++;
  }
  summary.groups.push({ label: g.label, titles: titles.length, resolved: ids.size, kept: cands.length, added, remainders: rem, new: added - rem });
  log(`${g.label}: ${titles.length} titles, ${ids.size} resolved, ${cands.length} kept, ${added} added (${rem} core remainders)`);
}
writeFileSync(o.out, [...rows].map(([id, r]) => [id, ...r].join("\t")).join("\n") + "\n");
summary.total = rows.size;
writeFileSync(`${o.out}.json`, `${JSON.stringify(summary, null, 2)}\n`);
log(`${rows.size} articles → ${o.out}`);
