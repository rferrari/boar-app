#!/usr/bin/env node
// Titles for a knowledge pack from a Wikipedia's categories: each category's articles, its subcategories' to a depth,
// kept when readers actually open them (pageviews over the last 12 months). The output feeds
// `pack:build -- --lang <code> --add-titles <file>`. See docs/KNOWLEDGE_PACKS.md.
//
//   node scripts/category-titles.mjs --lang pt --categories scripts/packs/lusophone-pt.txt --out build/lusophone-pt.txt
//
// The categories file has one category per line, without the namespace ("Samba"). "Name | 0" walks only that category's own
// pages; the default depth (--depth, 1) also takes its direct subcategories' pages. Lines starting with # are comments.
import { appendFileSync, existsSync, readFileSync, writeFileSync } from "node:fs";
import { keepCategoryTitle, operand } from "./lib/knowledge-pack-lib.mjs";
import { livingPoliticians } from "./lib/mediawiki.mjs";

const USER_AGENT = process.env.FETCH_USER_AGENT ?? "BOAR-knowledge-pack-builder/1.0 (https://github.com/rferrari/boar-app)";
const CATEGORY_NS = { pt: "Categoria", en: "Category", es: "Categoría" };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const log = (msg) => console.log(`[${new Date().toISOString().slice(11, 19)}] ${msg}`);

function args(argv) {
  const o = { lang: "pt", depth: 1, minViews: 1000, categories: undefined, out: undefined, keepLivingPoliticians: false };
  for (let i = 0; i < argv.length; i++) {
    const v = () => operand(argv, i++);
    switch (argv[i]) {
      case "--lang": o.lang = v(); break;
      case "--depth": o.depth = Number(v()); break;
      case "--min-views": o.minViews = Number(v()); break;
      case "--categories": o.categories = v(); break;
      case "--out": o.out = v(); break;
      // Views from a file (page_id, title, views per line, e.g. core-pack-titles.mjs's dump views) instead of the
      // per-article API, which rate-limits long lists; --min-views then counts the file's days.
      case "--views": o.views = v(); break;
      case "--keep-living-politicians": o.keepLivingPoliticians = true; break;
      default: throw new Error(`unknown option ${argv[i]}`);
    }
  }
  if (!o.categories || !o.out) throw new Error("usage: category-titles.mjs --lang pt --categories FILE --out FILE [--depth 1] [--min-views 1000]");
  if (!/^[a-z]{2,3}$/.test(o.lang)) throw new Error("--lang must be a Wikipedia language code");
  if (!Number.isInteger(o.depth) || o.depth < 0) throw new Error("--depth must be a whole number, 0 or more");
  if (!Number.isFinite(o.minViews) || o.minViews < 0) throw new Error("--min-views must be a number, 0 or more");
  return o;
}

async function getJson(url, attempt = 0) {
  let res;
  try {
    res = await fetch(url, { headers: { "User-Agent": USER_AGENT }, signal: AbortSignal.timeout(60000) });
  } catch (e) {
    // A dropped connection or a timeout: wait and retry like a 5xx.
    if (attempt >= 8) throw e;
    await sleep(Math.min(60000, 2000 * 2 ** attempt));
    return getJson(url, attempt + 1);
  }
  if ((res.status === 429 || res.status >= 500) && attempt < 8) {
    const after = Number(res.headers.get("retry-after"));
    await sleep(Number.isFinite(after) && after > 0 ? after * 1000 : Math.min(60000, 2000 * 2 ** attempt));
    return getJson(url, attempt + 1);
  }
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`HTTP ${res.status} for ${url}`);
  return res.json();
}

async function members(api, ns, category) {
  const pages = [], subcats = [];
  let cont = {};
  do {
    const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", list: "categorymembers", cmtitle: `${ns}:${category}`,
      cmtype: "page|subcat", cmlimit: "500", ...cont });
    const d = await getJson(`${api}?${q}`);
    for (const m of d?.query?.categorymembers ?? []) if (m.ns === 14) subcats.push(m.title); else if (m.ns === 0) pages.push(m.title);
    cont = d?.continue ?? null;
  } while (cont);
  return { pages: pages.filter((t) => keepCategoryTitle(t)), subcats: subcats.map((t) => t.replace(/^[^:]+:/, "")) };
}

async function yearlyViews(lang, title) {
  const end = new Date(); end.setUTCDate(1);
  const start = new Date(end); start.setUTCFullYear(end.getUTCFullYear() - 1);
  const ym = (d) => `${d.getUTCFullYear()}${String(d.getUTCMonth() + 1).padStart(2, "0")}01`;
  const url = `https://wikimedia.org/api/rest_v1/metrics/pageviews/per-article/${lang}.wikipedia/all-access/user/${encodeURIComponent(title.replace(/ /g, "_"))}/monthly/${ym(start)}/${ym(end)}`;
  const d = await getJson(url);
  return (d?.items ?? []).reduce((a, i) => a + i.views, 0);
}

async function main() {
  const o = args(process.argv.slice(2));
  const api = `https://${o.lang}.wikipedia.org/w/api.php`;
  const ns = CATEGORY_NS[o.lang] ?? "Category";
  const lines = readFileSync(o.categories, "utf8").split("\n").map((l) => l.trim()).filter((l) => l && !l.startsWith("#"));
  const found = new Map(); // title -> first category that gave it
  for (const line of lines) {
    const [name, d] = line.split("|").map((s) => s.trim());
    const depth = d === undefined ? o.depth : Number(d);
    if (!Number.isInteger(depth) || depth < 0) throw new Error(`${o.categories}: "${line}": the depth after | must be a whole number, 0 or more`);
    const seen = new Set([name]);
    let level = [name];
    for (let i = 0; i <= depth && level.length; i++) {
      const next = [];
      for (const c of level) {
        const m = await members(api, ns, c);
        for (const t of m.pages) if (!found.has(t)) found.set(t, name);
        if (i < depth) for (const s of m.subcats) if (!seen.has(s)) { seen.add(s); next.push(s); }
      }
      level = next;
    }
    log(`${name} (depth ${depth}): ${found.size} titles so far`);
  }
  const titles = [...found.keys()];
  // Pageviews are cached as they come (<out>.views.jsonl), so a stopped run resumes where it was.
  const cache = `${o.out}.views.jsonl`;
  const views = new Map();
  if (o.views) {
    for (const l of readFileSync(o.views, "utf8").split("\n")) { const [, t, v] = l.split("\t"); if (t) views.set(t, (views.get(t) ?? 0) + Number(v)); }
    for (const t of titles) if (!views.has(t)) views.set(t, 0);
  }
  // The API path's cache only: with --views the file's counts decide (a cached API count would override its zeros).
  if (!o.views && existsSync(cache)) for (const l of readFileSync(cache, "utf8").split("\n")) if (l) { const r = JSON.parse(l); views.set(r.t, r.v); }
  log(`${titles.length} titles; ${views.size} pageview counts cached, reading the rest (12 months)`);
  let n = 0;
  const pass = async (queue) => {
    const failed = [];
    const worker = async () => {
      while (queue.length) {
        const t = queue.shift();
        try {
          const v = await yearlyViews(o.lang, t);
          views.set(t, v);
          appendFileSync(cache, JSON.stringify({ t, v }) + "\n");
        } catch { failed.push(t); }
        if (++n % 500 === 0) log(`pageviews: ${views.size}/${titles.length}`);
      }
    };
    await Promise.all([worker(), worker()]);
    return failed;
  };
  let left = await pass(titles.filter((t) => !views.has(t)));
  for (let round = 1; left.length && round <= 3; round++) {
    log(`${left.length} titles failed; waiting a minute, then retry round ${round}`);
    await sleep(60000);
    left = await pass(left);
  }
  if (left.length) log(`${left.length} titles still without pageviews: left out (rerun to retry them)`);
  const kept = titles.filter((t) => (views.get(t) ?? -1) >= o.minViews).map((t) => [t, views.get(t)]);
  // No living politicians (BOAR's brand rule: not partisan). Wikidata: occupation politician (P106 Q82955) and no date
  // of death (P570). Historical figures stay.
  if (!o.keepLivingPoliticians) {
    const dropped = await livingPoliticians(api, kept.map(([t]) => t));
    for (let i = kept.length - 1; i >= 0; i--) if (dropped.has(kept[i][0])) kept.splice(i, 1);
    log(`${dropped.size} living politicians left out`);
    writeFileSync(o.out + ".politicians.txt", [...dropped].join("\n") + "\n");
  }
  kept.sort((a, b) => b[1] - a[1]);
  writeFileSync(o.out, kept.map(([t]) => t).join("\n") + "\n");
  writeFileSync(o.out + ".json", JSON.stringify({ lang: o.lang, minViews: o.minViews, categories: lines, walked: titles.length,
    kept: kept.length, byCategory: Object.fromEntries([...new Set(found.values())].map((c) => [c, kept.filter(([t]) => found.get(t) === c).length])) }, null, 2));
  log(`${kept.length} of ${titles.length} titles have at least ${o.minViews} views in 12 months: ${o.out}`);
}

main().catch((e) => { console.error(`✗ ${e.message}`); process.exit(1); });
