#!/usr/bin/env node
// The article lists of the Encyclopedia core packs (topic packs, EN and PT) for build-wiki-pack.mjs --select, and their
// pageviews (--pageviews). Build time only; see docs/KNOWLEDGE_PACKS.md ("Topic packs").
//
//   node scripts/core-pack-titles.mjs en --vital titles.json --index enwiki-…-index.txt.bz2 --redirects enwiki-…-redirect.sql.gz --out DIR
//   node scripts/core-pack-titles.mjs pt --vital titles.json --index ptwiki-…-index.txt.bz2 --redirects ptwiki-…-redirect.sql.gz \
//        --langlinks ptwiki-…-langlinks.sql.gz --lusophone lusophone-all-pt.txt --out DIR
//
// EN: Wikipedia's Vital Articles level 5 (the list build-knowledge-pack.mjs reads, titles.json).
// PT: Portuguese articles as written on pt.wikipedia (never translations), the union of
//   vital      the EN Vital 5 articles' pt.wikipedia articles (the pt page's interlanguage link to English);
//   quality    pt.wikipedia's featured and good articles (Categoria:!Artigos destacados, !Artigos bons);
//   lusophone  the Lusophone layer: scripts/packs/lusophone-pt.txt (mostly Brazil) and lusophone-countries-pt.txt (the
//              other Portuguese-speaking countries), each through category-titles.mjs (≥1,000 views a year, no living
//              politicians; or --views DIR/pt-dump-views.tsv --min-views 6 on the two daily dumps' views, as the v2 list),
//              the two outputs joined into the one --lusophone file:
//                node scripts/category-titles.mjs --lang pt --categories scripts/packs/lusophone-pt.txt --out DIR/lusophone-pt.txt
//                node scripts/category-titles.mjs --lang pt --categories scripts/packs/lusophone-countries-pt.txt --out DIR/lusophone-countries-pt.txt
//                sort -u DIR/lusophone-pt.txt DIR/lusophone-countries-pt.txt > DIR/lusophone-all-pt.txt
//   popular    pages in pt.wikipedia's monthly top 1,000 in at least 3 of the last 12 months (steady interest, not a
//              news spike), without living politicians.
// Pageviews come from Wikimedia's daily pageview dumps (--pageview-dumps pageviews-YYYYMMDD-user.bz2 …; the
// per-article API rate-limits a list this size): DIR/<lang>-pageviews.tsv is page_id<TAB>views over those days, for
// build-wiki-pack.mjs --pageviews with --pageview-days <number of dumps>.
// Output: DIR/<lang>-select.tsv (page_id, title, lists), DIR/<lang>-pageviews.tsv and DIR/<lang>-lists.json (counts).
import { existsSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { parseArgs } from "node:util";
import { keepCategoryTitle, wholeNumber } from "./lib/knowledge-pack-lib.mjs";
import { fileLines } from "./lib/lines.mjs";
import { parseIndexLine, parseLanglinkRows, parsePageviewLine, parseRedirectRows } from "./lib/wiki-pack-lib.mjs";

const UA = process.env.FETCH_USER_AGENT ?? "Mozilla/5.0 (X11; Linux x86_64) pack-title-lists/1.0";
const log = (m) => console.log(`[${new Date().toISOString().slice(11, 19)}] ${m}`);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// "views-only" as a third word (core-pack-titles.mjs pt views-only --pageview-dumps … --out DIR) only writes the views cache.
const [lang, ...rest0] = process.argv.slice(2);
const viewsOnly = rest0[0] === "views-only";
const rest = viewsOnly ? rest0.slice(1) : rest0;
const { values: o, positionals } = parseArgs({
  args: rest,
  allowPositionals: true,
  options: {
    vital: { type: "string" }, index: { type: "string" }, redirects: { type: "string" }, langlinks: { type: "string" },
    lusophone: { type: "string" }, out: { type: "string" }, months: { type: "string", default: "12" },
    "pageview-dumps": { type: "string", multiple: true }, "popular-months": { type: "string", default: "3" },
  },
});
// Checked before any list work: 0 or a non-number would leave no months (or no popular candidates) only at the end.
const monthsBack = wholeNumber("--months", o.months, 1);
const popularMonths = wholeNumber("--popular-months", o["popular-months"], 1);
// --pageview-dumps dumps/*.bz2: the shell gives the files after the first one as positionals.
if (positionals.length) o["pageview-dumps"] = [...(o["pageview-dumps"] ?? []), ...positionals];
if (viewsOnly && o.out && o["pageview-dumps"]?.length) {
  // handled in main
} else if (!["en", "pt"].includes(lang) || !o.vital || !o.index || !o.redirects || !o.out || (lang === "pt" && (!o.langlinks || !o.lusophone))) {
  console.log("usage: core-pack-titles.mjs en|pt --vital titles.json --index INDEX.bz2 --redirects REDIRECT.sql.gz --pageview-dumps A.bz2 [B.bz2 …] --out DIR [--langlinks GZ --lusophone TXT]");
  process.exit(1);
}

async function getJson(url, attempt = 0) {
  let res;
  try {
    res = await fetch(url, { headers: { "User-Agent": UA }, signal: AbortSignal.timeout(60000) });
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

// A truncated or unreadable dump fails the run (a cut .bz2 only shows in bzcat's exit code).
const lines = fileLines;

/** Page ids of `titles` (ns 0) from the dump index, following redirects once. Returns Map title -> [id, currentTitle]. */
async function resolve(titles) {
  const want = new Set(titles);
  const byTitle = new Map();
  const pass = async (wanted) => {
    const found = new Map();
    for await (const line of lines(o.index)) {
      const p = parseIndexLine(line);
      if (p && wanted.has(p[1]) && !found.has(p[1])) found.set(p[1], p[0]);
    }
    return found;
  };
  const first = await pass(want);
  const ids = new Set(first.values());
  const redirectOf = new Map();
  for await (const line of lines(o.redirects)) for (const [from, target] of parseRedirectRows(line)) if (ids.has(from)) redirectOf.set(from, target);
  const targets = new Set([...redirectOf.values()]);
  const second = targets.size ? await pass(targets) : new Map();
  for (const t of titles) {
    const id = first.get(t);
    if (id === undefined) continue;
    const target = redirectOf.get(id);
    if (target === undefined) byTitle.set(t, [id, t]);
    else if (second.has(target)) byTitle.set(t, [second.get(target), target]);
  }
  log(`resolved ${byTitle.size} of ${want.size} titles (${redirectOf.size} through a redirect)`);
  return byTitle;
}

const months = (() => {
  const end = new Date();
  end.setUTCDate(1);
  const out = [];
  for (let i = monthsBack; i >= 1; i--) {
    const d = new Date(Date.UTC(end.getUTCFullYear(), end.getUTCMonth() - i, 1));
    out.push([d.getUTCFullYear(), String(d.getUTCMonth() + 1).padStart(2, "0")]);
  }
  return out;
})();

/**
 * Views per page id of this wiki over the pageview dumps (user agents only), cached in DIR/<lang>-dump-views.tsv
 * (page_id, title, views: category-titles.mjs --views reads it too).
 */
async function dumpViews() {
  const cache = join(o.out, `${lang}-dump-views.tsv`);
  // The dumps the cache was summed over: other dumps (another day count) sum it again.
  const dumps = o["pageview-dumps"].map((f) => f.split("/").pop()).sort().join("\n") + "\n";
  const views = new Map();
  if (existsSync(cache) && existsSync(`${cache}.dumps`) && readFileSync(`${cache}.dumps`, "utf8") === dumps) {
    for (const l of readFileSync(cache, "utf8").split("\n")) { const [id, , v] = l.split("\t"); if (id) views.set(Number(id), Number(v)); }
    log(`pageviews: ${views.size} pages from ${cache}`);
    return views;
  }
  const prefix = `${lang}.wikipedia `;
  const titles = new Map();
  for (const f of o["pageview-dumps"]) {
    for await (const line of lines(f)) {
      if (!line.startsWith(prefix)) continue;
      const p = parsePageviewLine(line);
      if (p) {
        views.set(p.pageId, (views.get(p.pageId) ?? 0) + p.views);
        titles.set(p.pageId, p.title);
      }
    }
    log(`pageviews: ${f}: ${views.size} pages so far`);
  }
  // Written whole, then renamed: a run stopped while writing leaves no cut cache.
  writeFileSync(`${cache}.tmp`, [...views].map(([id, v]) => `${id}\t${titles.get(id)}\t${v}`).join("\n") + "\n");
  renameSync(`${cache}.tmp`, cache);
  writeFileSync(`${cache}.dumps`, dumps);
  return views;
}

async function categoryMembers(title) {
  const out = [];
  let cont = {};
  do {
    const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", list: "categorymembers", cmtitle: title,
      cmnamespace: "0", cmtype: "page", cmprop: "ids|title", cmlimit: "500", ...cont });
    const d = await getJson(`https://${lang}.wikipedia.org/w/api.php?${q}`);
    out.push(...(d?.query?.categorymembers ?? []).map((m) => m.title));
    cont = d?.continue ?? null;
  } while (cont);
  return out;
}

/** Titles in the monthly top 1,000 of at least --popular-months of the last months. */
async function topMonthly() {
  const months_ = new Map();
  for (const [y, m] of months) {
    const d = await getJson(`https://wikimedia.org/api/rest_v1/metrics/pageviews/top/${lang}.wikipedia/all-access/${y}/${m}/all-days`);
    for (const a of d?.items?.[0]?.articles ?? []) {
      const t = a.article.replace(/_/g, " ");
      if (keepCategoryTitle(t)) months_.set(t, (months_.get(t) ?? 0) + 1);
    }
    await sleep(1000);
  }
  return [...months_].filter(([, n]) => n >= popularMonths).map(([t]) => t);
}

/** Living politicians among `titles` (Wikidata: occupation politician, human, no date of death), as category-titles.mjs. */
const NOT_ONLY_POLITICS = new Set(["Q177220", "Q639669", "Q36834", "Q488205", "Q36180", "Q49757", "Q6625963", "Q33999",
  "Q2526255", "Q1028181", "Q201788", "Q2306091", "Q4964182", "Q4773904", "Q188094", "Q1930187", "Q2066131"]);
async function livingPoliticians(titles) {
  const out = new Set();
  for (let i = 0; i < titles.length; i += 50) {
    const batch = titles.slice(i, i + 50);
    const d = await getJson(`https://${lang}.wikipedia.org/w/api.php?${new URLSearchParams({ action: "query", format: "json", formatversion: "2", prop: "pageprops", ppprop: "wikibase_item", titles: batch.join("|") })}`);
    const byItem = new Map();
    for (const p of d?.query?.pages ?? []) if (p.pageprops?.wikibase_item) byItem.set(p.pageprops.wikibase_item, p.title);
    if (!byItem.size) continue;
    const w = await getJson(`https://www.wikidata.org/w/api.php?${new URLSearchParams({ action: "wbgetentities", format: "json", props: "claims", ids: [...byItem.keys()].join("|") })}`);
    for (const [id, e] of Object.entries(w?.entities ?? {})) {
      const c = e.claims ?? {};
      const politician = (c.P106 ?? []).some((x) => x.mainsnak?.datavalue?.value?.id === "Q82955");
      const human = (c.P31 ?? []).some((x) => x.mainsnak?.datavalue?.value?.id === "Q5");
      const other = (c.P106 ?? []).some((x) => NOT_ONLY_POLITICS.has(x.mainsnak?.datavalue?.value?.id));
      if (human && politician && !other && !c.P570) out.add(byItem.get(id));
    }
    await sleep(200);
  }
  return out;
}

async function main() {
  if (viewsOnly) return void (await dumpViews());
  const vital = JSON.parse(readFileSync(o.vital, "utf8"));
  const lists = new Map(); // page id -> { title, lists: Set }
  const add = (id, title, list) => {
    const e = lists.get(id) ?? { title, lists: new Set() };
    e.lists.add(list);
    lists.set(id, e);
  };
  const counts = {};
  if (lang === "en") {
    const r = await resolve(vital);
    for (const [, [id, title]] of r) add(id, title, "vital");
    counts.vital = { titles: vital.length, resolved: r.size };
  } else {
    // vital: the pt articles whose English interlanguage link is a Vital 5 title.
    const vitalSet = new Set(vital);
    const ptOfEn = new Map();
    for await (const line of lines(o.langlinks)) for (const [from, en] of parseLanglinkRows(line, "en")) if (vitalSet.has(en)) ptOfEn.set(from, en);
    const idsWanted = new Set(ptOfEn.keys());
    const titleOf = new Map();
    for await (const line of lines(o.index)) {
      const p = parseIndexLine(line);
      if (p && idsWanted.has(p[0]) && !titleOf.has(p[0])) titleOf.set(p[0], p[1]);
    }
    for (const [id, title] of titleOf) add(id, title, "vital");
    counts.vital = { enTitles: vital.length, ptArticles: titleOf.size };
    log(`vital: ${titleOf.size} pt articles`);

    const quality = [...(await categoryMembers("Categoria:!Artigos destacados")), ...(await categoryMembers("Categoria:!Artigos bons"))];
    const lus = readFileSync(o.lusophone, "utf8").split("\n").filter(Boolean);
    const popularAll = await topMonthly();
    log(`quality ${quality.length}, lusophone ${lus.length}, popular candidates ${popularAll.length}`);
    const r = await resolve([...new Set([...quality, ...lus, ...popularAll])]);
    for (const t of quality) if (r.has(t)) add(r.get(t)[0], r.get(t)[1], "quality");
    for (const t of lus) if (r.has(t)) add(r.get(t)[0], r.get(t)[1], "lusophone");
    // popular: no news spikes, no living politicians.
    const popular = popularAll.filter((t) => r.has(t)).map((t) => r.get(t));
    const politicians = await livingPoliticians(popular.map(([, t]) => t));
    const kept = popular.filter(([, t]) => !politicians.has(t));
    for (const [id, title] of kept) add(id, title, "popular");
    counts.quality = { titles: quality.length, resolved: quality.filter((t) => r.has(t)).length };
    counts.lusophone = { titles: lus.length, resolved: lus.filter((t) => r.has(t)).length };
    counts.popular = { inTop1000Months: popularMonths, candidates: popularAll.length, resolved: popular.length,
      livingPoliticians: politicians.size, kept: kept.length };
  }
  // Every selected page's views (the popularity signal), then the files.
  const pages = [...lists].map(([id, e]) => [id, e.title]);
  // Without --pageview-dumps the lists are written alone (views can be added to the pack later, build-wiki-pack.mjs
  // --embed-only --pageviews).
  const views = o["pageview-dumps"]?.length ? await dumpViews() : null;
  const onlyIn = {};
  for (const [, e] of lists) if (e.lists.size === 1) { const l = [...e.lists][0]; onlyIn[l] = (onlyIn[l] ?? 0) + 1; }
  counts.total = lists.size;
  counts.onlyInOneList = onlyIn;
  if (views) counts.withPageviews = pages.filter(([id]) => views.has(id)).length;
  counts.popularMonths = `${months[0].join("-")} to ${months[months.length - 1].join("-")}`;
  counts.pageviewDumps = (o["pageview-dumps"] ?? []).map((f) => f.split("/").pop());
  writeFileSync(join(o.out, `${lang}-select.tsv`), [...lists].map(([id, e]) => `${id}\t${e.title}\t${[...e.lists].join(",")}`).join("\n") + "\n");
  if (views) writeFileSync(join(o.out, `${lang}-pageviews.tsv`), pages.map(([id]) => `${id}\t${views.get(id) ?? 0}`).join("\n") + "\n");
  writeFileSync(join(o.out, `${lang}-lists.json`), JSON.stringify(counts, null, 2) + "\n");
  log(`${lang}: ${lists.size} articles -> ${join(o.out, `${lang}-select.tsv`)}; ${JSON.stringify(counts)}`);
}

main().catch((e) => {
  console.error(`✗ ${e.stack ?? e.message}`);
  process.exit(1);
});
