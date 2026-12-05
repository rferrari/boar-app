#!/usr/bin/env node
// Builds the English word list NothingRelevant uses to tell a rare real word ("hubby", "decaf", "defog") from a name
// no pack has (engine/src/main/resources/team/sopa/boar/engine/rag/en-words.txt). Source: 12dicts 3of6all.txt
// (International/, 12dicts 6.0.2 by Alan Beale, public domain: http://wordlist.aspell.net/12dicts/). Only lower-case
// words of 3+ letters that the English Encyclopedia core has in at most --max-df passages: a word the core has more
// often is in any large English pack, and the rule never asks about it. Build time only; needs Node 22 (node:sqlite).
//
//   node scripts/build-en-words.mjs --words 3of6all.txt --pack wiki-core-en.v2.sqlite \
//     --out android-native/engine/src/main/resources/team/sopa/boar/engine/rag/en-words.txt [--max-df 5]
import { readFileSync, writeFileSync } from "node:fs";
import { parseArgs } from "node:util";
import { DatabaseSync } from "node:sqlite";

const { values: o } = parseArgs({ options: { words: { type: "string" }, pack: { type: "string" }, out: { type: "string" }, "max-df": { type: "string", default: "5" } } });
if (!o.words || !o.pack || !o.out) throw new Error("usage: build-en-words.mjs --words 3of6all.txt --pack wiki-core-en.v2.sqlite --out en-words.txt [--max-df 5]");
const maxDf = Number(o["max-df"]);
const words = [...new Set(readFileSync(o.words, "latin1").split(/\r?\n/).map((w) => w.trim()).filter((w) => /^[a-z]{3,}$/.test(w)))].sort();
const db = new DatabaseSync(o.pack, { readOnly: true });
const tok = db.prepare("SELECT value FROM meta WHERE key = 'tokenizer'").get()?.value ?? "porter unicode61 remove_diacritics 2";
db.exec(`CREATE VIRTUAL TABLE temp.q USING fts5(x, tokenize='${tok}'); CREATE VIRTUAL TABLE temp.qv USING fts5vocab(temp, q, row);
         CREATE VIRTUAL TABLE temp.fv USING fts5vocab(main, fts, row);`);
const del = db.prepare("DELETE FROM temp.q"), ins = db.prepare("INSERT INTO temp.q (x) VALUES (?)"), term = db.prepare("SELECT term FROM temp.qv");
const df = db.prepare("SELECT doc FROM df WHERE term = ?"), fv = db.prepare("SELECT doc FROM temp.fv WHERE term = ?");
const keep = words.filter((w) => {
  del.run(); ins.run(w);
  const t = term.get()?.term;
  if (!t) return false;
  const n = df.get(t)?.doc ?? fv.get(t)?.doc ?? 0;
  return n <= maxDf;
});
const head = `# 12dicts 3of6all (public domain, Alan Beale), words in at most ${maxDf} passages of ${o.pack.split("/").pop()}; scripts/build-en-words.mjs\n`;
writeFileSync(o.out, head + keep.join("\n") + "\n");
console.log(`${keep.length} of ${words.length} words -> ${o.out}`);
