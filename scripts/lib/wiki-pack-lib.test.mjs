import { describe, it, expect } from "vitest";
import {
  capText,
  chunkVecsStay,
  embedOnlyMeta,
  leadCacheFile,
  remainderText,
  parsePageviewLine,
  parseLanglinkRows,
  chunkArticle,
  cleanWikivoyage,
  normalizeUrl,
  infoboxText,
  isTable,
  leadChunkIndex,
  leadOf,
  parseDumpPage,
  parseIndexLine,
  parseRedirectRows,
} from "./wiki-pack-lib.mjs";

const ARTICLE = [
  "# Sample",
  "Lead paragraph one. It has two sentences.",
  "Lead paragraph two.",
  "## History",
  "Early history paragraph.",
  "### Later",
  "Later history paragraph.",
  "## Data",
  "| a | b |\n| 1 | 2 |\n| 3 | 4 |",
].join("\n\n");

describe("leadOf", () => {
  it("stops at the first level-2 heading", () => {
    expect(leadOf(ARTICLE)).toBe("# Sample\n\nLead paragraph one. It has two sentences.\n\nLead paragraph two.\n");
  });
  it("caps a long lead at a paragraph boundary", () => {
    const text = `${"a".repeat(30)}\n\n${"b".repeat(30)}\n\n${"c".repeat(30)}`;
    expect(leadOf(text, 70)).toBe(`${"a".repeat(30)}\n\n${"b".repeat(30)}`);
  });
});

describe("chunkArticle", () => {
  it("never crosses a heading and leaves heading lines out", () => {
    const spans = chunkArticle(ARTICLE, 60, 90);
    const pieces = spans.map(([s, e]) => ARTICLE.slice(s, e));
    expect(pieces.some((p) => p.includes("Lead paragraph one") && p.includes("History"))).toBe(false);
    expect(pieces.every((p) => !/^#/.test(p))).toBe(true);
    expect(pieces).toContain("Early history paragraph.");
    expect(pieces).toContain("Later history paragraph.");
  });
  it("packs short paragraphs together up to the target size", () => {
    const [first] = chunkArticle(ARTICLE, 1000, 1500);
    expect(ARTICLE.slice(...first)).toBe("Lead paragraph one. It has two sentences.\n\nLead paragraph two.");
  });
  it("splits an oversized paragraph at sentence ends", () => {
    const long = Array.from({ length: 40 }, (_, i) => `Sentence number ${i} is here.`).join(" ");
    const spans = chunkArticle(long, 200, 300);
    expect(spans.length).toBeGreaterThan(3);
    for (const [s, e] of spans) expect(e - s).toBeLessThanOrEqual(300);
    expect(long.slice(spans[0][0], spans[0][1]).trimEnd().endsWith(".")).toBe(true);
  });
  it("uses UTF-16 offsets, like String.slice in the app", () => {
    const text = "# T\n\nÉmile 🐗 lived here.";
    const [[s, e]] = chunkArticle(text);
    expect(text.slice(s, e)).toBe("Émile 🐗 lived here.");
  });
});

describe("helpers", () => {
  it("detects tables", () => {
    expect(isTable("| a | b |\n| 1 | 2 |")).toBe(true);
    expect(isTable("prose\n| a |\nmore prose")).toBe(false);
  });
  it("flattens infoboxes", () => {
    expect(infoboxText(JSON.stringify([{ data: { Capital: "Canberra", Long: "x".repeat(300) } }]))).toBe("Key facts: Capital: Canberra");
    expect(infoboxText("[]")).toBe("");
    expect(infoboxText("not json")).toBe("");
  });
  it("skips an infobox-only first chunk when picking the lead", () => {
    const text = "Key facts: a: b\n\nThe lead.";
    expect(leadChunkIndex(text, [[0, 15], [17, 26]])).toBe(1);
    expect(leadChunkIndex("The lead.", [[0, 9]])).toBe(0);
  });
});

describe("dump parsing", () => {
  it("reads main-namespace redirect rows", () => {
    const line = "INSERT INTO `redirect` VALUES (10,0,'Computer_accessibility','',''),(12,4,'Wikipedia_page','',''),(13,0,'O\\'Brien_(name)',NULL,NULL);";
    expect(parseRedirectRows(line)).toEqual([
      [10, "Computer accessibility"],
      [13, "O'Brien (name)"],
    ]);
    expect(parseRedirectRows("-- comment")).toEqual([]);
  });
  it("reads index lines with colons in titles", () => {
    expect(parseIndexLine("616:12:Anarchism")).toEqual([12, "Anarchism"]);
    expect(parseIndexLine("616:99:Star Wars: A New Hope")).toEqual([99, "Star Wars: A New Hope"]);
  });
  it("parses a dump page", () => {
    const xml = `<page><title>Rome &amp; around</title><ns>0</ns><id>7</id><revision><id>99</id><text bytes="3">Hi &lt;b&gt;</text></revision></page>`;
    expect(parseDumpPage(xml)).toEqual({ id: 7, ns: "0", title: "Rome & around", redirect: null, text: "Hi <b>" });
    expect(parseDumpPage(`<page><title>A</title><ns>0</ns><id>1</id><redirect title="B" /><text>#REDIRECT</text></page>`).redirect).toBe("B");
  });
});

describe("cleanWikivoyage", () => {
  it("keeps listings as list items and drops other templates, refs and tables", () => {
    const wikitext = [
      "{{pagebanner|Banner.jpg}}",
      "'''Rome''' is the [[Italy|Italian]] capital.<ref>x</ref>",
      "==See==",
      "* {{see| name=Colosseum | address=Piazza del Colosseo | price=€18 | content=The [[amphitheatre]].}}",
      '{| class="wikitable"\n|-\n| a\n|}',
    ].join("\n");
    expect(cleanWikivoyage(wikitext)).toBe(
      "Rome is the Italian capital.\n\n## See\n\n- Colosseum: Piazza del Colosseo. €18. The amphitheatre."
    );
  });

  it("drops image links whose captions span several lines", () => {
    const wikitext = "[[File:Heimlich.jpg|thumb|Abdominal thrusts\n1 - fist above the navel\n2 - pull inward and up]]\nChoking is a blocked airway.";
    expect(cleanWikivoyage(wikitext)).toBe("Choking is a blocked airway.");
  });

  it("drops image links whose captions hold nested links", () => {
    const wikitext = "[[File:Trail.jpg|thumb|A trail in [[Jotunheimen]], [[Norway]]]]\nHiking is walking in [[nature]].";
    expect(cleanWikivoyage(wikitext)).toBe("Hiking is walking in nature.");
  });
});

describe("normalizeUrl", () => {
  it("encodes raw titles and leaves encoded URLs alone", () => {
    expect(normalizeUrl("https://en.wikipedia.org/wiki/Quantum cryptography")).toBe("https://en.wikipedia.org/wiki/Quantum_cryptography");
    expect(normalizeUrl("https://en.wikipedia.org/wiki/Diffie–Hellman key exchange")).toBe("https://en.wikipedia.org/wiki/Diffie%E2%80%93Hellman_key_exchange");
    expect(normalizeUrl("https://en.wikipedia.org/wiki/Diffie%E2%80%93Hellman_key_exchange")).toBe("https://en.wikipedia.org/wiki/Diffie%E2%80%93Hellman_key_exchange");
    expect(normalizeUrl("https://www.ready.gov/some page")).toBe("https://www.ready.gov/some%20page");
  });
});

describe("cleanWikivoyage strips comments and tags to a fixed point (CodeQL js/incomplete-multi-character-sanitization)", () => {
  it("leaves no comment when one hides inside another", () => {
    const out = cleanWikivoyage("Rome. <!-<!-- -->- hidden -->");
    expect(out).not.toContain("<!--");
    expect(out).not.toContain("hidden");
  });
  it("leaves no tag from nested tags", () => {
    expect(cleanWikivoyage("Rome <b<i>>is</i></b> old.")).not.toMatch(/<[^>]*>/);
  });
});

describe("capText", () => {
  const art = "# T\n\nLead one.\n\nLead two.\n\n## A\n\nAlpha para one.\n\nAlpha para two.\n\n## B\n\nBeta para.";
  it("keeps a short article whole", () => {
    expect(capText(art, 10000)).toBe(art);
    expect(capText(art, 0)).toBe(art);
  });
  it("cuts at a paragraph boundary and never splits a paragraph", () => {
    const cut = capText(art, art.indexOf("Alpha para two") + 5);
    expect(cut).toBe("# T\n\nLead one.\n\nLead two.\n\n## A\n\nAlpha para one.");
  });
  it("drops a heading left with no text under it", () => {
    const cut = capText(art, art.indexOf("## B") + 6);
    expect(cut.endsWith("Alpha para two.")).toBe(true);
  });
  it("keeps the lead even when the cap falls inside it, cut like leadOf", () => {
    const cut = capText(art, 20);
    expect(cut).toBe("# T\n\nLead one.");
  });
});

describe("parseLanglinkRows", () => {
  it("keeps one language's links, unescaped, with spaces", () => {
    const line = "INSERT INTO `langlinks` VALUES (12,'en','Anarchism'),(12,'es','Anarquismo'),(15,'en','Rock \\'n\\' roll'),(16,'en','Big_Ben'),(17,'en','');";
    expect(parseLanglinkRows(line, "en")).toEqual([[12, "Anarchism"], [15, "Rock 'n' roll"], [16, "Big Ben"]]);
    expect(parseLanglinkRows("-- comment", "en")).toEqual([]);
  });
});

describe("parsePageviewLine", () => {
  it("reads the page id and the day's views", () => {
    expect(parsePageviewLine("pt.wikipedia Mata_Atlântica 47915 desktop 123 A4B7C10")).toEqual({ pageId: 47915, title: "Mata Atlântica", views: 123 });
    expect(parsePageviewLine("en.wikipedia Some_title_with spaces 12 mobile-web 5 E5")).toEqual({ pageId: 12, title: "Some title with spaces", views: 5 });
    expect(parsePageviewLine("en.wikipedia Main_Page null desktop 99 A99")).toBeNull();
  });
});

describe("an --embed-only run's metadata", () => {
  const stored = {
    language: "pt",
    name: "Enciclopédia",
    sources: JSON.stringify({ ptwiki: { shards: ["a.parquet"], articles: 10 }, selection: { file: "pt-select.tsv", sha256: "ab" } }),
    params: JSON.stringify({ capChars: 6000, leadChars: 2500, embedTop: 0 }),
  };
  it("refuses a run in another language than the pack's (its keyword index is that language's)", () => {
    expect(() => embedOnlyMeta(stored, { language: "en", sources: "{}", params: "{}" })).toThrow(/--lang pt/);
  });
  it("keeps the text build's selection, params and name unless this run gives new ones", () => {
    const m = embedOnlyMeta(stored, {
      language: "pt",
      sources: JSON.stringify({ ptwiki: { shards: ["a.parquet"], articles: 10 }, pageviews: "pt-pageviews.tsv", days: 2 }),
      params: JSON.stringify({ capChars: 0, leadChars: 2500, embedTop: 5000 }),
    });
    expect(JSON.parse(m.sources)).toEqual({
      ptwiki: { shards: ["a.parquet"], articles: 10 }, selection: { file: "pt-select.tsv", sha256: "ab" }, pageviews: "pt-pageviews.tsv", days: 2,
    });
    expect(JSON.parse(m.params)).toEqual({ capChars: 6000, leadChars: 2500, embedTop: 5000 });
    expect(m.name).toBe("Enciclopédia");
  });
  it("takes a pack without a stored language as English (built before --lang)", () => {
    expect(() => embedOnlyMeta({ name: "Old" }, { language: "pt", sources: "{}", params: "{}" })).toThrow(/pack is in "en".*--lang en/);
    expect(() => embedOnlyMeta({ name: "Old" }, { language: "en", sources: "{}", params: "{}" })).not.toThrow();
  });
  it("takes this run's values for a pack with no stored metadata", () => {
    const m = embedOnlyMeta({}, { language: "en", sources: JSON.stringify({ enwiki: {} }), params: JSON.stringify({ capChars: 0, embedTop: 0 }), name: "X" });
    expect(JSON.parse(m.sources)).toEqual({ enwiki: {} });
    expect(JSON.parse(m.params)).toEqual({ capChars: 0, embedTop: 0 });
    expect(m.name).toBe("X");
  });
});

describe("leadCacheFile", () => {
  const leads = [{ articleId: 1, title: "A", body: "alpha" }, { articleId: 2, title: "B", body: "beta" }];
  it("is the same file for the same model and the same leads in the same order", () => {
    expect(leadCacheFile("p.sqlite", "ab".repeat(32), 0, leads)).toBe(leadCacheFile("p.sqlite", "ab".repeat(32), 0, leads.map((l) => ({ ...l }))));
    expect(leadCacheFile("p.sqlite", "ab".repeat(32), 0, leads)).toMatch(/^p\.sqlite\.leads-abababababab-0-2-[0-9a-f]{16}\.f32$/);
  });
  it("changes with the leads (same count), their order, their text or the model", () => {
    const base = leadCacheFile("p.sqlite", "ab".repeat(32), 0, leads);
    const other = [{ articleId: 3, title: "C", body: "gamma" }, leads[1]];
    expect(leadCacheFile("p.sqlite", "ab".repeat(32), 0, other)).not.toBe(base);
    expect(leadCacheFile("p.sqlite", "ab".repeat(32), 0, [leads[1], leads[0]])).not.toBe(base);
    expect(leadCacheFile("p.sqlite", "ab".repeat(32), 0, [leads[0], { ...leads[1], body: "beta2" }])).not.toBe(base);
    expect(leadCacheFile("p.sqlite", "cd".repeat(32), 0, leads)).not.toBe(base);
  });
});

describe("remainderText", () => {
  const art = "# T\n\nLead one.\n\n## A\n\nAlpha para one.\n\nAlpha para two.\n\n### A1\n\nDeep para.\n\n## B\n\nBeta para.";
  it("returns what follows the skip cut, with the headings in force put back", () => {
    const cut = art.indexOf("Alpha para two") + 5;
    const head = capText(art, cut);
    const rest = remainderText(art, cut);
    expect(rest.startsWith("## A\n\nAlpha para two.")).toBe(true);
    expect(rest.endsWith("Beta para.")).toBe(true);
    expect(head.length + rest.length).toBeGreaterThan(art.length - 10);
  });
  it("drops headings the remainder opens with itself", () => {
    const cut = art.indexOf("## B") + 2;
    expect(remainderText(art, cut)).toBe("## B\n\nBeta para.");
  });
  it("stops at the cap and is empty when nothing is past the skip", () => {
    const cut = art.indexOf("Alpha para two") + 5;
    const rest = remainderText(art, cut, art.indexOf("### A1") + 3);
    expect(rest).toBe("## A\n\nAlpha para two.");
    expect(remainderText(art, 10000)).toBe("");
  });
});

describe("chunkVecsStay", () => {
  it("keeps a pack's chunk_vecs only when the leads are embedded again with the model that made them", () => {
    expect(chunkVecsStay("aa", "aa")).toBe(true);
    expect(chunkVecsStay("aa", "bb")).toBe(false);
    expect(chunkVecsStay("", "")).toBe(false);
    expect(chunkVecsStay(undefined, "bb")).toBe(false);
  });
});
