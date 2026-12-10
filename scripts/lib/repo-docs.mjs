// Documents from specification repositories (Ethereum EIPs and ERCs, Bitcoin BIPs, ethereum.org's docs) for a topic
// pack's JSONL shards (fetch-topic-sources.mjs, job type "repo"). Each file's own licence is checked: a document whose
// licence isn't one that allows redistribution here is refused (null), whatever the repository says overall.

/** A Markdown (or MediaWiki) file's front matter `---\nkey: value\n---` as an object, and the body after it. */
export function frontMatter(src) {
  const m = src.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n?/);
  if (!m) return { meta: {}, body: src };
  const meta = {};
  for (const line of m[1].split(/\r?\n/)) {
    const kv = line.match(/^([\w-]+):\s*(.*)$/);
    if (kv) meta[kv[1].toLowerCase()] = kv[2].trim().replace(/^["']|["']$/g, "");
  }
  return { meta, body: src.slice(m[0].length) };
}

/** Plain text of Markdown: link and emphasis words kept, images, comments and HTML tags dropped, code kept as text. */
export function markdownText(md) {
  let t = md.replace(/<!--[\s\S]*?-->/g, " ").replace(/[ \t]*\{#[\w-]+\}[ \t]*$/gm, "");
  t = t.replace(/!\[[^\]]*\]\([^)]*\)/g, " ");
  t = t.replace(/\[([^\]]+)\]\([^)]*\)/g, "$1").replace(/\[([^\]]+)\]\[[^\]]*\]/g, "$1");
  t = t.replace(/```[^\n]*\n([\s\S]*?)```/g, "$1");
  t = t.replace(/`([^`]+)`/g, "$1");
  t = t.replace(/(\*\*|__)(.+?)\1/g, "$2").replace(/(^|[^*\w])\*([^*\n]+)\*(?=[^*\w]|$)/g, "$1$2");
  let prev;
  do { prev = t; t = t.replace(/<[^<>]*>/g, " "); } while (t !== prev);
  t = t.replace(/&nbsp;/g, " ").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");
  return t.split("\n").map((l) => l.replace(/[ \t]+/g, " ").trimEnd()).join("\n").replace(/\n{3,}/g, "\n\n").trim();
}

/** Plain text of MediaWiki markup (BIPs): headings as ##, links to their words, bold/italic marks and tags dropped. */
export function mediawikiText(src) {
  let t = src.replace(/<!--[\s\S]*?-->/g, " ");
  t = t.replace(/^(={2,6})\s*(.*?)\s*\1\s*$/gm, (_, eq, h) => `\n${"#".repeat(Math.max(2, eq.length - 1))} ${h}\n`);
  t = t.replace(/\[\[(?:[^\]|]*\|)?([^\]]+)\]\]/g, "$1");
  t = t.replace(/\[(?:https?:)?\/\/\S+\s+([^\]]+)\]/g, "$1").replace(/\[(?:https?:)?\/\/(\S+)\]/g, "$1");
  t = t.replace(/'{2,5}/g, "");
  let prev;
  do { prev = t; t = t.replace(/<[^<>]*>/g, " "); } while (t !== prev);
  t = t.replace(/&nbsp;/g, " ").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");
  return t.split("\n").map((l) => l.replace(/[ \t]+/g, " ").trimEnd()).join("\n").replace(/\n{3,}/g, "\n\n").trim();
}

const month = (d) => (/^\d{4}-\d{2}/.test(d ?? "") ? d.slice(0, 7) : "");
const tag = (status, date) => [status, month(date)].filter(Boolean).join(", ");

/** An EIP or ERC ([kind]) file → { number, title, text, license }, or null without the CC0 waiver. */
export function eipDocument(src, { kind, url }) {
  if (!/Copyright and related rights waived via \[?CC0/i.test(src)) return null;
  const { meta, body } = frontMatter(src);
  const number = Number(meta.eip);
  if (!number || !meta.title) return null;
  const head = tag(meta.status, meta.created);
  const title = `${kind}-${number}: ${meta.title}${head ? ` (${head})` : ""}`;
  const text = markdownText(body.replace(/\n## Copyright[\s\S]*$/, ""));
  const lead = [meta.description, meta.category ? `Type: ${meta.type ?? ""}${meta.type ? ", " : ""}${meta.category}` : meta.type ? `Type: ${meta.type}` : "",
    meta.requires ? `Requires: ${meta.requires}` : ""].filter(Boolean).join("\n");
  return { number, title, text: `# ${title}\n\n${lead ? `${lead}\n\n` : ""}${text}`, url, license: "CC0 1.0 (Copyright and related rights waived via CC0)" };
}

/** BIP 2's recommended and acceptable licences that allow redistribution in this pack, plus public domain. */
const BIP_LICENSES = { "CC0-1.0": "CC0 1.0", PD: "Public domain", "BSD-2-Clause": "BSD-2-Clause", "BSD-3-Clause": "BSD-3-Clause",
  FSFAP: "FSF All Permissive License", "CC-BY-4.0": "CC BY 4.0", "CC-BY-SA-4.0": "CC BY-SA 4.0", MIT: "MIT" };

/** A BIP (.mediawiki or .md) → { number, title, text, license }, or null when its licence isn't in [BIP_LICENSES]. */
export function bipDocument(src, { url }) {
  const pre = src.match(/<pre>([\s\S]*?)<\/pre>/)?.[1] ?? frontMatter(src).meta;
  const field = (k) => (typeof pre === "string" ? pre.match(new RegExp(`^\\s*${k}:\\s*(.+)$`, "mi"))?.[1]?.trim() : pre[k.toLowerCase()]);
  const number = Number(field("BIP"));
  const lic = field("License")?.split(/\s+/)[0];
  if (!number || !lic || !BIP_LICENSES[lic]) return null;
  const head = tag(field("Status"), field("Created") ?? field("Assigned"));
  const title = `BIP-${number}: ${field("Title")}${head ? ` (${head})` : ""}`;
  // The copyright holders (BSD and MIT keep their notice with the text): the Authors (or older Author) field, every
  // continuation line, names only.
  const authorBlock = typeof pre === "string" ? pre.match(/^\s*Authors?:\s*([\s\S]*?)(?=^\s*[A-Z][\w-]*:)/m)?.[1] : pre.authors ?? pre.author;
  const authors = (authorBlock ?? "").split(/\n|,/).map((x) => x.replace(/<[^>]*>|\([^)]*\)/g, "").trim()).filter(Boolean);
  const body = src.replace(/<pre>[\s\S]*?<\/pre>/, "").replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n?/, "");
  const text = /\.md$/.test(url) ? markdownText(body) : mediawikiText(body);
  return { number, title, text: `# ${title}\n\n${authors.length ? `Authors: ${authors.join(", ")}\n\n` : ""}${text}`, url, license: BIP_LICENSES[lic] };
}

/** An ethereum.org content page (Markdown, English only) → { title, text, license }, or null. */
export function ethOrgDocument(src, { url }) {
  const { meta, body } = frontMatter(src);
  if (!meta.title || (meta.lang && meta.lang !== "en")) return null;
  const title = `${meta.title} (ethereum.org)`;
  return { title, text: `# ${title}\n\n${meta.description ? `${meta.description}\n\n` : ""}${markdownText(body)}`, url,
    license: "MIT (ethereum.org contributors; licence text in the pack's notice)" };
}
