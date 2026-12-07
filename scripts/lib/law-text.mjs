// Official law texts (statutes as published by the state) → pack documents, one per division (Título / Capítulo),
// with the division path as headings. Pure helpers for scripts/fetch-law-pt.mjs, unit-tested in law-text.test.mjs.
// Only the law's own text is kept: revoked wording (struck through on planalto.gov.br) and the publisher's change notes
// ("Redação dada pela Lei nº …", "Incluído pela …", "Vide …") are dropped, so no editorial matter is copied.
import { decodeEntities } from "./prep-lib.mjs";

const NOTE = /\(\s*(Redação dada|Redacção dada|Incluíd[oa]|Acrescid[oa]|Revogad[oa]|Renumerad[oa]|Vide|Vigência|Regulamento|Regulamentação|Promulgação|Produção de efeito|Retificad[oa]|Revigorad[oa]|Suprimid[oa]|Transformad[oa]|Alterad[oa]|Declaração|Execução suspensa|Expressão)[^()]*(\([^()]*\)[^()]*)*\)/gi;
// The same notes when their parentheses are split across tags or missing.
const LOOSE_NOTE = /\(?\s*(?:Redação dada|Incluíd[oa]|Acrescid[oa]|Revogad[oa]|Renumerad[oa]|Vide|Regulamento)\s+(?:pel[oa]s?\s+|n[oa]s?\s+)?(?:Lei|Decreto|Decreto-[Ll]ei|Emenda|Medida|ADI|ADC|ADPF|Resolução|Lei Complementar|Constitucional)[^()\n]{0,120}?(?:\d{1,2}\.\d{1,2}\.\d{4}|de\s+\d{4}|\d{4})\s*\)?(?:\s*\(?\s*(?:Vigência|Produção de efeitos?)\s*\)?)*/g;
// The publisher's page header and link lines ("Presidência da República / Casa Civil / …", "Vigência", "Texto
// compilado"): a line (or a <br> part of one) made only of these is dropped. The same words inside an article stay
// ("Compete à Casa Civil …" is the statute).
// One header word or more, separated by whitespace (a single way to match each space: no exponential backtracking).
const BOILERPLATE_LINE = /^\s*(?:Vigência|Produção de efeitos?|Mensagem de veto|Texto compilado|Regulamento|Presidência da República|Casa Civil|Secretaria-Geral|Subchefia para Assuntos Jurídicos)(?:\s+(?:Vigência|Produção de efeitos?|Mensagem de veto|Texto compilado|Regulamento|Presidência da República|Casa Civil|Secretaria-Geral|Subchefia para Assuntos Jurídicos))*\s*$/;
// Brazil writes SEÇÃO, Portugal SECÇÃO.
const DIVISION = /^(PARTE|LIVRO|T[ÍI]TULO|CAP[ÍI]TULO|SEC?[ÇC][ÃA]O|Sec?[çc][ãa]o|SUBSEC?[ÇC][ÃA]O|Subsec?[çc][ãa]o)\b/;
// An article line: "Art. 1º", "Art 2", "Artigo 1.º", "ARTIGO 3".
const ARTICLE = /^(?:Art\.|Art\s|Artigo\s)/i;
const LEVEL = { PARTE: 1, LIVRO: 2, TITULO: 3, CAPITULO: 4, SECAO: 5, SUBSECAO: 6 };
const levelOf = (line) => {
  const w = line.match(DIVISION)?.[1];
  if (!w) return 0;
  return LEVEL[w.normalize("NFD").replace(/\p{M}/gu, "").toUpperCase().replace("SECC", "SEC")] ?? 0;
};

/** The paragraphs of a law page's HTML as plain lines, without struck-through text and change notes. */
export function lawParagraphs(html) {
  const body = html
    .replace(/<head[\s\S]*?<\/head>/i, " ")
    .replace(/<(script|style)\b[\s\S]*?<\/\1>/gi, " ")
    .replace(/<(strike|s|del)\b[^>]*>[\s\S]*?<\/\1>/gi, " ")
    // Source line breaks inside a paragraph are spaces; paragraphs end at the tags below.
    .replace(/\s+/g, " ")
    .replace(/<br\s*\/?>/gi, " \u0001 ")
    .replace(/<\/(p|div|h\d|li|tr|table|blockquote)>/gi, "\n")
    .replace(/<[^>]+>/g, " ");
  return decodeEntities(body)
    .replace(/ /g, " ")
    .replace(NOTE, " ")
    .replace(LOOSE_NOTE, " ")
    .split("\n")
    .map((l) => l.replace(/[ \t\r]+/g, " ").trim())
    .filter((l) => l && !/^(\u0001\s*)+$/.test(l))
    .map((l) => {
      // A division heading keeps its name on the same line ("CAPÍTULO III – Dos Direitos Básicos"); elsewhere a
      // line break is a space.
      const parts = l.split("\u0001").map((x) => x.trim()).filter((x) => x && !BOILERPLATE_LINE.test(x));
      return DIVISION.test(parts[0] ?? "") ? parts.join(" – ") : parts.join(" ");
    })
    .filter(Boolean);
}

/**
 * Lines → documents: a new document at every division at or above `splitLevel` (default: Capítulo), titled with the
 * law's name and the division path; a division heading followed by its name on the next line is joined to it.
 * Documents shorter than `minChars` are joined to the next one.
 */
export function lawDocuments(lines, { law, splitLevel = 4, minChars = 400, maxChars = 30000 } = {}) {
  const docs = [];
  const path = [];
  let cur = { path: [], lines: [] };
  const flush = () => {
    const text = cur.lines.join("\n\n").trim();
    if (text) docs.push({ path: [...cur.path], text, first: cur.lines.find((l) => /^Art(\.|igo)\s*\d/i.test(l))?.match(/^Art(?:\.|igo)\s*[\d.ºo°]+/i)?.[0] });
    cur = { path: [...path], lines: [] };
  };
  for (let i = 0; i < lines.length; i++) {
    let line = lines[i];
    const level = levelOf(line);
    if (level) {
      // "TÍTULO II" alone, then "DOS DIREITOS…" on the next line.
      const next = lines[i + 1];
      if (!line.includes("–") && next && !levelOf(next) && !ARTICLE.test(next) && next.length < 160) {
        line = `${line} – ${next}`;
        i++;
      }
      path.length = Math.max(0, level - 1);
      path[level - 1] = line;
      const textSoFar = cur.lines.join("\n\n").length;
      if ((level <= splitLevel && textSoFar >= minChars) || textSoFar >= maxChars) flush();
      else if (!cur.lines.length) cur.path = [...path];
      cur.lines.push(`${"#".repeat(Math.min(6, level + 1))} ${line}`);
      continue;
    }
    // A long run without division headings (a constitution without Títulos in its markup) is cut before an article.
    if (/^Art(\.|igo)\s*\d/i.test(line) && cur.lines.join("\n\n").length >= maxChars) {
      flush();
      cur.part = (cur.part ?? 1) + 1;
    }
    cur.lines.push(line);
  }
  flush();
  return docs.map((d) => {
    const parts = d.path.filter(Boolean);
    const where = parts.map((p) => p.split(" – ")[0]).join(", ");
    const name = parts.at(-1)?.split(" – ").slice(1).join(" – ");
    const title = where ? `${law} – ${where}${name ? `: ${name}` : ""}` : d.first ? `${law} – a partir do ${d.first.replace(/^Art(?:igo|\.)?\s*/i, "artigo ")}` : law;
    return { title, text: d.text };
  });
}

/**
 * pdftotext output of a gazette or law PDF → paragraph lines: page headers/footers (page numbers, "Jornal da República",
 * "Série I, N.º…", "I SÉRIE — NÚMERO…") dropped, hyphenated and wrapped lines joined; a new line starts at an article,
 * a division heading, a numbered or lettered item, or after a line ending a sentence.
 */
export function pdfLawLines(text) {
  const raw = text.replace(/\f/g, "\n").split("\n").map((l) => l.replace(/\s+/g, " ").trim());
  const header = /^(\d{1,4}|Página \d+.*|Jornal da Rep[úu]blica.*|S[ée]rie I.*|I S[ÉE]RIE.*|BOLETIM DA REP[ÚU]BLICA.*|\d+ DE [A-ZÇ]+ DE \d{4}.*|(Segunda|Terça|Quarta|Quinta|Sexta)-[Ff]eira,? \d+ de \S+ de \d{4}.*|S[áa]bado,? \d+ de .*|Domingo,? \d+ de .*|www\.dre\.pt|\d{6,})$/i;
  const starts = /^(Art(\.|igo)\s*\d|ARTIGO|\d+\s*[.–-]\s|\d+\.º|[a-z]\)\s|[IVXL]+\s*[–-]\s|§|PARTE|LIVRO|T[ÍI]TULO|CAP[ÍI]TULO|SEC?[ÇC][ÃA]O|SUBSEC?[ÇC][ÃA]O|Sec?[çc][ãa]o|Subsec?[çc][ãa]o)/;
  const out = [];
  for (const l of raw) {
    if (!l || header.test(l)) {
      if (!l && out.length && out.at(-1) !== "") out.push("");
      continue;
    }
    const prev = out.at(-1);
    if (prev && prev !== "" && !starts.test(l) && !/[.:;!?]$/.test(prev) && !DIVISION.test(prev)) out[out.length - 1] = prev.endsWith("-") ? prev.slice(0, -1) + l : `${prev} ${l}`;
    else out.push(l);
  }
  // Blank lines only separated paragraphs while joining.
  return out.filter((l) => l !== "");
}
