// MediaWiki API helpers for topic-pack fetchers (build time only): category
// crawls, prefix listings, page wikitext in batches, and wikitext → pack text.
import { cleanWikivoyage } from "./wiki-pack-lib.mjs";

export const UA = "BOAR-pack-builder/0.1 (https://github.com/rferrari/boar-app)";
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * GET with retries on rate limiting (429, 5xx, an HTML error page where JSON was expected, or MediaWiki's maxlag /
 * ratelimited error). Any other MediaWiki error, which the API sends with HTTP 200 as {"error": …}, is thrown: a caller
 * reading `query` and `continue` would otherwise take it as the last page and keep a partial list.
 */
export async function get(url, { json = true, attempt = 0, retryMs = 5000 } = {}) {
  const res = await fetch(url, { headers: { "User-Agent": UA } });
  const body = await res.text();
  const data = json && res.ok && body.trimStart().startsWith("{") ? JSON.parse(body) : undefined;
  const apiError = data?.error;
  const limited = res.status === 429 || res.status >= 500 || (json && !body.trimStart().startsWith("{"))
    || ["maxlag", "ratelimited"].includes(apiError?.code);
  if (limited && attempt < 6) {
    await sleep(retryMs * 2 ** attempt);
    return get(url, { json, attempt: attempt + 1, retryMs });
  }
  if (!res.ok) throw new Error(`${url}: HTTP ${res.status}`);
  if (apiError) throw new Error(`${url}: MediaWiki error ${apiError.code}: ${apiError.info ?? ""}`);
  return json ? data : body;
}

// Headings in the pack are markdown ("## Treatment"); cleanWikivoyage already writes them.
export const SKIP_SECTIONS = /\n#{2,3} (See also|References|Notes|Footnotes|External links|Further reading|Bibliography|Sources)\s*\n[\s\S]*$/;
export function wikiText(title, wikitext) {
  const body = cleanWikivoyage(wikitext).replace(SKIP_SECTIONS, "").trim();
  return `# ${title}\n\n${body}`;
}

export async function categoryPages(api, roots, depth) {
  const pages = new Set();
  const seenCats = new Set();
  let frontier = roots.map((c) => `Category:${c}`);
  for (let d = 0; d <= depth && frontier.length; d++) {
    const next = [];
    for (const cat of frontier) {
      if (seenCats.has(cat)) continue;
      seenCats.add(cat);
      let cont = {};
      do {
        const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", list: "categorymembers", cmtitle: cat, cmlimit: "500", cmtype: "page|subcat", ...cont });
        const j = await get(`${api}?${q}`);
        for (const m of j.query.categorymembers) {
          if (m.ns === 14) next.push(m.title);
          else if (m.ns === 0) pages.add(m.title);
        }
        cont = j.continue ?? null;
        await sleep(300);
      } while (cont);
    }
    frontier = next;
  }
  return [...pages];
}

export async function prefixPages(api, prefixes) {
  const pages = [];
  for (const p of prefixes) {
    let cont = {};
    do {
      const q = new URLSearchParams({ action: "query", format: "json", formatversion: "2", list: "allpages", apprefix: p, aplimit: "500", apfilterredir: "nonredirects", ...cont });
      const j = await get(`${api}?${q}`);
      pages.push(...j.query.allpages.map((x) => x.title));
      cont = j.continue ?? null;
      await sleep(300);
    } while (cont);
  }
  return pages;
}

/** Wikitext of up to 50 pages per request; redirects followed (their titles in `aliases`), missing pages skipped. */
export async function* wikitexts(api, titles) {
  for (let i = 0; i < titles.length; i += 50) {
    const q = new URLSearchParams({
      action: "query", format: "json", formatversion: "2", prop: "revisions|info", rvprop: "content|ids", rvslots: "main",
      inprop: "url", redirects: "1", titles: titles.slice(i, i + 50).join("|"),
    });
    const j = await get(`${api}?${q}`);
    const aliases = new Map();
    for (const r of j.query.redirects ?? []) aliases.set(r.to, [...(aliases.get(r.to) ?? []), r.from]);
    for (const p of j.query.pages ?? []) {
      const rev = p.revisions?.[0];
      if (p.missing || !rev) continue;
      yield { id: p.pageid, title: p.title, url: p.fullurl, revid: rev.revid, wikitext: rev.slots.main.content, aliases: aliases.get(p.title) ?? [] };
    }
    await sleep(1000);
  }
}

// Occupations that keep a living politician in: singer, musician, composer, singer-songwriter, writer, poet, novelist,
// actor, film director, painter, historian, sociologist, philosopher, anthropologist, economist, journalist, athlete.
const NOT_ONLY_POLITICS = new Set(["Q177220", "Q639669", "Q36834", "Q488205", "Q36180", "Q49757", "Q6625963", "Q33999",
  "Q2526255", "Q1028181", "Q201788", "Q2306091", "Q4964182", "Q4773904", "Q188094", "Q1930187", "Q2066131"]);

/** Titles of living politicians (Wikidata: occupation politician, human, no date of death, no artist/scholar occupation). */
export async function livingPoliticians(api, titles) {
  const out = new Set();
  for (let i = 0; i < titles.length; i += 50) {
    const batch = titles.slice(i, i + 50);
    const d = await get(`${api}?${new URLSearchParams({ action: "query", format: "json", formatversion: "2", prop: "pageprops", ppprop: "wikibase_item", titles: batch.join("|") })}`);
    const byItem = new Map();
    for (const p of d?.query?.pages ?? []) if (p.pageprops?.wikibase_item) byItem.set(p.pageprops.wikibase_item, p.title);
    if (!byItem.size) continue;
    const w = await get(`https://www.wikidata.org/w/api.php?${new URLSearchParams({ action: "wbgetentities", format: "json", props: "claims", ids: [...byItem.keys()].join("|") })}`);
    for (const [id, e] of Object.entries(w?.entities ?? {})) {
      const c = e.claims ?? {};
      const politician = (c.P106 ?? []).some((x) => x.mainsnak?.datavalue?.value?.id === "Q82955");
      const human = (c.P31 ?? []).some((x) => x.mainsnak?.datavalue?.value?.id === "Q5");
      // Someone who is also an artist, writer or scholar (Gilberto Gil, a minister of culture) stays: their work is the point.
      const other = (c.P106 ?? []).some((x) => NOT_ONLY_POLITICS.has(x.mainsnak?.datavalue?.value?.id));
      if (human && politician && !other && !c.P570) out.add(byItem.get(id));
    }
  }
  return out;
}
