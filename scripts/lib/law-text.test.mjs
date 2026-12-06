import { describe, it, expect } from "vitest";
import { lawDocuments, lawParagraphs } from "./law-text.mjs";

const html = `<html><head><title>x</title></head><body>
<p align="center">CAPÍTULO I<br>Disposições Gerais</p>
<p>Art. 1º Esta lei estabelece normas.</p>
<p><strike>Art. 2º Texto revogado.</strike></p>
<p>Art. 2º Texto em vigor. <a href="#">(Redação dada pela Lei nº 14.181, de 2021)</a></p>
<p align="center">CAPÍTULO II</p><p>Dos Direitos</p>
<p>Art. 3º São direitos (Vide Lei nº 1, de 2000) básicos: I - a vida;</p>
</body></html>`;

describe("lawParagraphs", () => {
  it("drops struck-through text and change notes, joins a heading's lines", () => {
    const lines = lawParagraphs(html);
    expect(lines).toContain("CAPÍTULO I – Disposições Gerais");
    expect(lines.join("\n")).not.toContain("revogado");
    expect(lines.join("\n")).not.toContain("Redação dada");
    expect(lines.join("\n")).not.toContain("Vide");
    expect(lines).toContain("Art. 2º Texto em vigor.");
  });
});

describe("lawDocuments", () => {
  it("cuts at chapters, titles each part with its division, and joins a heading to its name line", () => {
    const docs = lawDocuments(lawParagraphs(html), { law: "Lei X", minChars: 10 });
    expect(docs.map((d) => d.title)).toEqual(["Lei X – CAPÍTULO I: Disposições Gerais", "Lei X – CAPÍTULO II: Dos Direitos"]);
    expect(docs[1].text.startsWith("##### CAPÍTULO II – Dos Direitos")).toBe(true);
    expect(docs[1].text).toContain("Art. 3º São direitos básicos: I - a vida;");
  });
});

import { pdfLawLines } from "./law-text.mjs";
describe("pdfLawLines", () => {
  it("joins wrapped lines (an article keeps its heading), drops page headers, starts a line at each article", () => {
    const t = "Jornal da República\nSérie I, N.º 12\nArtigo 1.º\nObjeto\nA presente lei regula os direi-\ntos dos consumidores e\na sua proteção.\n12\nArtigo 2.º\nTexto.";
    expect(pdfLawLines(t)).toEqual(["Artigo 1.º Objeto A presente lei regula os direitos dos consumidores e a sua proteção.", "Artigo 2.º Texto."]);
  });
});

describe("law-text review fixes", () => {
  it("drops the publisher's header lines but keeps the same words inside an article", () => {
    const page = `<html><body><p>Presidência da República<br>Casa Civil<br>Subchefia para Assuntos Jurídicos</p>
<p>Vigência</p>
<p>Art. 5º Compete à Casa Civil da Presidência da República coordenar os atos.</p></body></html>`;
    const lines = lawParagraphs(page);
    expect(lines).toEqual(["Art. 5º Compete à Casa Civil da Presidência da República coordenar os atos."]);
  });

  it("never takes an \"Artigo 1.º\" line as an unnamed division's name", () => {
    const lines = ["CAPÍTULO I", "Artigo 1.º A presente lei regula os direitos dos consumidores.", "CAPÍTULO II – Dos deveres", "Artigo 2.º Texto."];
    const docs = lawDocuments(lines, { law: "Lei X", minChars: 10 });
    expect(docs[0].title).toBe("Lei X – CAPÍTULO I");
    expect(docs[0].text).toContain("Artigo 1.º A presente lei regula");
  });

  it("knows Portugal's SECÇÃO and SUBSECÇÃO as divisions", () => {
    const lines = ["CAPÍTULO I – Geral", "SECÇÃO I – Âmbito", "Artigo 1.º Texto.", "SUBSECÇÃO I – Regras", "Artigo 2.º Texto."];
    const text = lawDocuments(lines, { law: "Lei X", minChars: 10_000 })[0].text;
    expect(text).toContain("###### SECÇÃO I – Âmbito");
    expect(text).toContain("###### SUBSECÇÃO I – Regras");
  });

  it("starts a new PDF line at Brazil's SEÇÃO and Seção headings", () => {
    expect(pdfLawLines("Texto sem ponto final\nSEÇÃO II\nArt. 2º Texto.")).toEqual(["Texto sem ponto final", "SEÇÃO II", "Art. 2º Texto."]);
    expect(pdfLawLines("Texto sem ponto final\nSeção III\nArt. 3º Texto.")).toEqual(["Texto sem ponto final", "Seção III", "Art. 3º Texto."]);
  });
});
