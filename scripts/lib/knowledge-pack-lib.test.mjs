import { describe, it, expect } from "vitest";
import { keepCategoryTitle, chunkIntro, cleanIntro, operand, parseArgs, quantizeInt8, vitalListPages, wholeNumber } from "./knowledge-pack-lib.mjs";

// Same math as the app's retrieval: plain cosine, and cosine against an int8 vector stored as raw bytes
// (the per-vector scale cancels out).
function cosineSimilarity(a, b) {
  let dot = 0;
  let normA = 0;
  let normB = 0;
  for (let i = 0; i < a.length; i++) {
    dot += a[i] * b[i];
    normA += a[i] * a[i];
    normB += b[i] * b[i];
  }
  if (normA === 0 || normB === 0) return 0;
  return dot / (Math.sqrt(normA) * Math.sqrt(normB));
}

function cosineSimilarityInt8(query, bytes) {
  const v = new Int8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  let dot = 0;
  let normQ = 0;
  let normV = 0;
  for (let i = 0; i < v.length; i++) {
    dot += query[i] * v[i];
    normQ += query[i] * query[i];
    normV += v[i] * v[i];
  }
  if (normQ === 0 || normV === 0) return 0;
  return dot / (Math.sqrt(normQ) * Math.sqrt(normV));
}

describe("parseArgs", () => {
  it("defaults to Vital Articles level 5", () => {
    expect(parseArgs([])).toMatchObject({ level: 5, id: "wiki-vital5", chunkChars: 600, maxChunks: 3, threads: 4 });
  });
  it("names custom builds and validates values", () => {
    expect(parseArgs(["--titles", "t.txt"])).toMatchObject({ id: "wiki-custom", titlesFile: "t.txt" });
    expect(parseArgs(["--level", "4", "--limit", "100"])).toMatchObject({ level: 4, id: "wiki-vital4", limit: 100 });
    expect(() => parseArgs(["--level", "3"])).toThrow(/4 or 5/);
    expect(() => parseArgs(["--id", "Bad Id"])).toThrow(/lowercase/);
    expect(() => parseArgs(["--threads", "0"])).toThrow(/positive/);
    expect(() => parseArgs(["--bogus"])).toThrow(/unknown option/);
  });
});

describe("vitalListPages", () => {
  it("keeps list pages, drops the index, archives and alerts", () => {
    const pages = [
      "Wikipedia:Vital articles/Level 5",
      "Wikipedia:Vital articles/Level 5/Arts",
      "Wikipedia:Vital articles/Level 5/People/Writers and journalists",
      "Wikipedia:Vital articles/Level 5/Article alerts",
      "Wikipedia:Vital articles/Level 5/Article alerts/Archive 1",
      "Wikipedia:Vital articles/Level 4/History",
    ];
    expect(vitalListPages(pages, 5)).toEqual([
      "Wikipedia:Vital articles/Level 5/Arts",
      "Wikipedia:Vital articles/Level 5/People/Writers and journalists",
    ]);
  });
});

describe("chunking", () => {
  it("cleans whitespace and empty paragraphs", () => {
    expect(cleanIntro("  A  b.\n\n\nC   d.  ")).toBe("A b.\nC d.");
  });

  it("splits on sentence boundaries near the target, keeping at most maxChunks", () => {
    const sentence = "This sentence has exactly fifty characters in it. ";
    const text = sentence.repeat(40).trim();
    const chunks = chunkIntro(text, 200, 3);
    expect(chunks).toHaveLength(3);
    for (const c of chunks) {
      expect(c.length).toBeLessThanOrEqual(200);
      expect(c.endsWith(".")).toBe(true);
    }
  });

  it("keeps a short introduction whole and drops fragments", () => {
    const intro = "Napoleon Bonaparte was a French military and political leader.";
    expect(chunkIntro(intro, 600, 3)).toEqual([intro]);
    expect(chunkIntro("Hi.", 600, 3)).toEqual([]);
  });
});

describe("int8 embeddings", () => {
  it("keep cosine similarity within a hair of the float vectors", () => {
    const dims = 384;
    let seed = 7;
    const rand = () => ((seed = (seed * 1103515245 + 12345) % 2 ** 31) / 2 ** 31) - 0.5;
    const vectors = Float32Array.from({ length: dims * 3 }, rand);
    const { data, scales } = quantizeInt8(vectors, dims);
    expect(scales).toHaveLength(3);
    const query = Float32Array.from({ length: dims }, rand);
    for (let i = 0; i < 3; i++) {
      const exact = cosineSimilarity(query, vectors.subarray(i * dims, (i + 1) * dims));
      const bytes = new Uint8Array(data.buffer, data.byteOffset + i * dims, dims);
      expect(Math.abs(cosineSimilarityInt8(query, bytes) - exact)).toBeLessThan(0.01);
    }
  });
});

describe("titles a category walk keeps", () => {
  it("keeps articles", () => {
    for (const t of ["Samba", "Bossa nova", "Mata Atlântica", "Pantanal", "Fado"]) expect(keepCategoryTitle(t)).toBe(true);
  });
  it("keeps articles whose title has a colon that isn't a namespace", () => {
    for (const t of ["CSI: Miami", "Star Wars: Episódio IV", "Missão: Impossível", "Re:Zero"]) expect(keepCategoryTitle(t)).toBe(true);
  });
  it("leaves out lists, disambiguation pages and other namespaces", () => {
    for (const t of ["Lista de museus do Brasil", "Lista das capitais do Brasil", "Listas de telenovelas", "Samba (desambiguação)",
      "Categoria:Samba", "Predefinição:Samba", "Wikipédia:Artigos destacados", "Anexo:Lista de telenovelas da Rede Globo",
      "Especial:Pesquisar", "Special:Search", "Usuário(a) Discussão:Fulano", "Category talk:Samba", "Portal:Brasil"])
      expect(keepCategoryTitle(t)).toBe(false);
  });
  it("leaves out English lists and disambiguation pages too, and keeps English articles", () => {
    for (const t of ["List of museums in London", "Lists of countries", "Example (disambiguation)", "Mercury (Disambiguation)"])
      expect(keepCategoryTitle(t)).toBe(false);
    for (const t of ["Listening", "Liszt", "Blacklist", "Disambiguation (film)", "Star Wars: Episode IV"]) expect(keepCategoryTitle(t)).toBe(true);
  });
});

describe("operand", () => {
  it("returns the value after a flag", () => {
    expect(operand(["--views", "a.tsv"], 0)).toBe("a.tsv");
  });
  it("refuses a flag at the end or followed by another flag", () => {
    expect(() => operand(["--out", "x", "--views"], 2)).toThrow(/--views needs a value/);
    expect(() => operand(["--views", "--out", "x"], 0)).toThrow(/--views needs a value/);
  });
});

describe("wholeNumber", () => {
  it("accepts whole numbers at or above the minimum", () => {
    expect(wholeNumber("--cap-chars", "0", 0)).toBe(0);
    expect(wholeNumber("--cap-chars", "12000", 0)).toBe(12000);
    expect(wholeNumber("--months", "12", 1)).toBe(12);
  });
  it("refuses text, fractions, infinities and numbers under the minimum", () => {
    for (const v of ["12000x", "abc", "", "1.5", "Infinity", "-1", undefined]) expect(() => wholeNumber("--cap-chars", v, 0)).toThrow(/--cap-chars/);
    expect(() => wholeNumber("--months", "0", 1)).toThrow(/--months must be a whole number, 1 or more/);
  });
});
