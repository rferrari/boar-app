# Licences of the content BOAR ships or offers

What the app shows about the licences of its knowledge packs, what a pack must carry, and the content decisions adam
made after the licence audit of 5 Dec 2026 (`~/Desktop/handoff/files/license-audit-20261205/RESULT.md`). This is not
legal advice; the audit gives the sources for each call.

## What the app shows

- **Licence and sources** (About › Knowledge packs, and the link on each installed pack's card on Knowledge): for every
  installed pack, from its own `meta` table:
  - name and `license`, with the legal code of each Creative Commons licence it names, as an address to copy;
  - `sources`: each text source with its document count and licences (build inputs such as `selection`, `redirects`
    and `pageviews` are left out);
  - the day it was built (`builtAt`);
  - `notice`, as the pack wrote it. A pack without one gets the general statement: authors in each article's history,
    and the changes listed below.
- **About › Credits**: the libraries and models, Wikipedia in English and Portuguese, then for the packs:
  - the statement of changes: "converted to plain text and shortened; passages selected and compressed for answers";
  - the CC BY-SA 4.0 legal code (https://creativecommons.org/licenses/by-sa/4.0/);
  - the credit lines a source requires, only while an installed pack holds its text, found in the pack's meta (no
    per-pack list in the app): CDC's non-endorsement line ("Source: CDC. BOAR's use of this material does not imply
    endorsement by CDC, HHS or the U.S. Government…") and NLM's "Courtesy of MedlinePlus from the National Library of
    Medicine";
  - "Built with Llama", with the Llama 3.2 licence's notice, while the catalog offers a Llama model.
- **Under an answer**: each source keeps its line `Label — URL (licence)`. When the pack's `article_meta` has an
  `attribution` column (Stack Exchange-style author credit), its text follows: `Label — URL (licence) · <attribution>`.
- **Law texts**: an answer that cites the law pack (`law-lusophone-pt-150kc-r2`, source `lawtext`) says once, under it, that it is
  not legal advice and may be out of date. The pack's licence view shows the same line above its notice.

## What a pack's meta should carry

Builders (`~/projects/boar-go-pack-builder`, `scripts/build-wiki-pack.mjs`) write:

| key | what |
|---|---|
| `license` | the licences of the text actually in the pack (no "Wikivoyage" in a pack without Wikivoyage) |
| `notice` | source and snapshot, licence with its URL, where the authors are, the changes made, and "this pack file is distributed under CC BY-SA 4.0; each document keeps its own licence" |
| `sources` | one entry per source of text, keyed by its id (`enwiki`, `ptwiki`, `enwikivoyage`, `wikisource`, `lawtext`…), with its counts and licences |
| `credits` (optional) | credit lines a source requires, one per line, shown in About as written |
| `disclaimer` (optional) | a warning to show above the notice (the law pack carries its own in `notice` today; the app adds its translated line for `lawtext`) |
| `article_meta.attribution` (optional column) | per-document authors to credit |

## Decisions (adam, 5 Dec 2026)

### WikEM is not offered to general users until it is rebuilt

WikEM (`cp-wikem-en`) is CC BY-SA 4.0, so the licence allows it. It is written for emergency clinicians (doses,
procedures), and the current pack is format 1 with no URL, licence or notice per document, embedded with the old
search model.

- Not in the catalog for general users.
- Before it is offered again: rebuild it as a format-2 pack with `article_meta` (URL and licence per document), a
  `notice`, and the app's search model; then offer it only behind a clinician warning ("written for emergency
  clinicians; not for self-treatment"), or not at all.

### ENEM content only in a Boar Labs "Simulado ENEM" plugin

ENEM items are published by INEP under CC BY-ND 3.0, with third-party excerpts quoted under art. 46, III of Lei
9.610/98. They are not built as a search pack (they would pollute normal chat and contaminate ENEM evaluations).

- Allowed only in a future Boar Labs plugin, "Simulado ENEM": show an item, take the user's letter, reveal INEP's
  answer.
- Items verbatim: no rewriting, translation or merging (ND). Each with its credit, "INEP/MEC, ENEM <year>, Caderno N,
  questão Q", the PDF's address, and the item's own source citation.
- Text-only items: items with figures are left out.
- An explanation BOAR writes is a separate text, labelled as BOAR's, never merged into the item.
- Never in a pack or set used to evaluate on the same ENEM year.
