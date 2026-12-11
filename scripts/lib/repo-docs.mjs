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

// Code is set aside before tags are dropped and put back after: a "<" and a later ">" in code ("gas_used <= gas_limit",
// "base_fee > 0") are comparisons, not a tag (CodeRabbit, EIP-1559's reference code).
const KEEP = /\u0000(\d+)\u0000/g;
function setAside(t, re, inner, kept) {
  return t.replace(re, (...m) => `\u0000${kept.push(inner(...m)) - 1}\u0000`);
}
const putBack = (t, kept) => t.replace(KEEP, (_, i) => kept[Number(i)]);

/** Inline tags go without a trace ("<b>bold</b>." stays "bold."); a block tag leaves a space. */
const INLINE = /^(?:a|abbr|b|code|em|i|kbd|s|small|span|strong|sub|sup|u)$/i;
function dropTags(t) {
  // An address in angle brackets (<name@host>) goes too: the pack's notice says e-mail addresses are left out.
  // Both repeat until nothing changes, so a nested one ("<<a@b>>") goes whole (CodeQL).
  let prev;
  do {
    prev = t;
    t = t.replace(/<+[^<>\s@]+@[^<>\s]+>+/g, "");
    t = t.replace(/<\/?([A-Za-z][\w:-]*)(?:\s[^<>]*)?\/?>/g, (_, name) => (INLINE.test(name) ? "" : " "));
  } while (t !== prev);
  return t;
}

/** Plain text of Markdown: link and emphasis words kept, images, comments and HTML tags dropped, code kept as text. */
export function markdownText(md) {
  const kept = [];
  // A fence closes only on a line of the same character, at least as long, with nothing after it (CommonMark); it may be
  // indented, as in a list. Inline code too is set aside before comments go.
  let t = setAside(md, /^[ \t]*(([`~])\2{2,})[^\n]*\n([\s\S]*?)\n[ \t]*\1\2*[ \t]*$/gm, (_, _f, _c, code) => `${code}\n`, kept);
  t = setAside(t, /`([^`\n]+)`/g, (_, code) => code, kept);
  t = t.replace(/<!--[\s\S]*?-->/g, " ");
  t = t.replace(/[ \t]*\{#[\w-]+\}[ \t]*$/gm, "");
  t = t.replace(/!\[[^\]]*\]\([^)]*\)/g, " ");
  // A link to an e-mail address, or labelled with one, goes whole; any other keeps its words.
  t = t.replace(/\[([^\]]+)\]\(([^)]*)\)/g, (_, label, href) => (/^mailto:/i.test(href) && label.includes("@") ? "" : label)).replace(/\[([^\]]+)\]\[[^\]]*\]/g, "$1");
  t = t.replace(/(\*\*|__)(.+?)\1/g, "$2").replace(/(^|[^*\w])\*([^*\n]+)\*(?=[^*\w]|$)/g, "$1$2");
  t = dropTags(t);
  return finish(t, kept);
}

/** Entities decoded and spaces tidied in the prose; the code set aside goes back as it was, its indentation kept (CodeRabbit). */
function finish(t, kept) {
  t = t.replace(/&nbsp;/g, " ").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&amp;/g, "&");
  t = t.split("\n").map((l) => l.replace(/[ \t]+/g, " ").trimEnd()).join("\n").replace(/\n{3,}/g, "\n\n").trim();
  return putBack(t, kept);
}

/** Plain text of MediaWiki markup (BIPs): headings as ##, links to their words, bold/italic marks and tags dropped. */
export function mediawikiText(src) {
  const kept = [];
  let t = setAside(src, /<(source|syntaxhighlight|pre|code)\b[^>]*>([\s\S]*?)<\/\1>/gi, (_, _tag, code) => code, kept);
  t = t.replace(/<!--[\s\S]*?-->/g, " ");
  // A mailto link goes with its address; a name as its label stays (the notice: no e-mail addresses).
  t = t.replace(/\[mailto:\S+(?:\s+([^\]]*))?\]/gi, (_, label) => (label && !label.includes("@") ? label : ""));
  t = t.replace(/^(={2,6})\s*(.*?)\s*\1\s*$/gm, (_, eq, h) => `\n${"#".repeat(Math.max(2, eq.length - 1))} ${h}\n`);
  t = t.replace(/\[\[(?:[^\]|]*\|)?([^\]]+)\]\]/g, "$1");
  t = t.replace(/\[(?:https?:)?\/\/\S+\s+([^\]]+)\]/g, "$1").replace(/\[(?:https?:)?\/\/(\S+)\]/g, "$1");
  t = t.replace(/'{2,5}/g, "");
  t = dropTags(t);
  return finish(t, kept);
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
  // The preamble: <pre> (MediaWiki), a leading fenced block (Markdown BIPs, such as BIP 3), or front matter.
  const fence = src.match(/^\s*```[^\n]*\n([\s\S]*?)\n```[ \t]*\n?/);
  const pre = src.match(/<pre>([\s\S]*?)<\/pre>/)?.[1] ?? fence?.[1] ?? frontMatter(src).meta;
  const field = (k) => (typeof pre === "string" ? pre.match(new RegExp(`^\\s*${k}:\\s*(.+)$`, "mi"))?.[1]?.trim() : pre[k.toLowerCase()]);
  const number = Number(field("BIP"));
  const lic = field("License")?.split(/\s+/)[0];
  if (!number || !lic || !BIP_LICENSES[lic]) return null;
  // BIP 2 lets the code carry its own licence (License-Code): one of its alternatives must be allowed here too.
  const code = field("License-Code");
  if (code && !code.split(/\s+OR\s+/i).some((c) => BIP_LICENSES[c.trim()])) return null;
  const head = tag(field("Status"), field("Created") ?? field("Assigned"));
  const title = `BIP-${number}: ${field("Title")}${head ? ` (${head})` : ""}`;
  // The copyright holders (BSD and MIT keep their notice with the text): the Authors (or older Author) field, every
  // continuation line, names only.
  const authorBlock = typeof pre === "string" ? pre.match(/^\s*Authors?:\s*([\s\S]*?)(?=^\s*[A-Z][\w-]*:)/m)?.[1] : pre.authors ?? pre.author;
  const authors = (authorBlock ?? "").split(/\n|,/).map((x) => x.split("<")[0].replace(/\([^)]*\)/g, "").trim()) // the name before any "<address>" (CodeQL).filter(Boolean);
  const body = (fence ? src.slice(fence[0].length) : src).replace(/<pre>[\s\S]*?<\/pre>/, "").replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n?/, "");
  const text = /\.md$/.test(url) ? markdownText(body) : mediawikiText(body);
  return { number, title, text: `# ${title}\n\n${authors.length ? `Authors: ${authors.join(", ")}\n\n` : ""}${text}`, url, license: `${BIP_LICENSES[lic]}${code ? `; code: ${code}` : ""}` };
}

/** An ethereum.org content page (Markdown, English only) → { title, text, license }, or null. */
export function ethOrgDocument(src, { url }) {
  const { meta, body } = frontMatter(src);
  if (!meta.title || (meta.lang && meta.lang !== "en")) return null;
  const title = `${meta.title} (ethereum.org)`;
  return { title, text: `# ${title}\n\n${meta.description ? `${meta.description}\n\n` : ""}${markdownText(body)}`, url,
    license: "MIT (ethereum.org contributors; licence text in the pack's notice)" };
}
