# Knowledge packs

BOAR answers from an offline knowledge base on the phone. The APK carries 300 short built-in articles. Everything else
comes in **knowledge packs**: one SQLite file each, with the article text, a keyword search index and embeddings
(vectors), all built on a computer so the phone doesn't have to index anything.

## Using the ready-made packs

Setup offers two packages (`tiers` in `android-native/app/src/main/assets/boar-data/catalog.json`, `SetupPackage` in
the app):

- **Essential** (tier `essential`): the Wikipedia Vital Articles pack, `wiki-vital5-en-5500c-r2` (about 405 MB). For a
  Portuguese setup it is the Portuguese core, `wiki-core-pt-6000c-r2` (about 344 MB), without the English Vital Articles.
- **Encyclopedia** (tier `encyclopedia`): the million most-read English articles, `wiki-top1m-en-5500c-r2` (about
  7.2 GB), or for a Portuguese setup `wiki-all-pt-6000c-r2` (989,446 articles, about 4.3 GB). On Hugging Face only: a
  GitHub release asset holds at most 2 GB, so these have no `fallbackUrl`.

No package adds another one's pack. Setup picks Essential when it fits in the free space; it never picks the
Encyclopedia for the user. Without room for Essential, its card says how much space to free, and **Go on without a
library** installs the models alone (`SetupPackage.NONE`, no tier): BOAR answers from its 300 built-in articles and
the user's files until a pack is added in Knowledge. The 8.5 MB Basic packs (`wiki-essential-en-5500c-r2`,
`wiki-essential-pt-6000c-r2`) left setup on Dec 12, 2026: they stay in the catalog as `"hidden": true`, so a phone that
has one keeps it listed, searched and removable, and no one else is offered it. On the same page, **Add topics** offers
the topic packs of the setup language. Packs download from the Hugging Face dataset `BOAR-App/boar-knowledge-packs`
(`sourceUrl`), with the GitHub release `knowledge-packs` as the fallback (`fallbackUrl`).

### Wikipedia tiers

The Wikipedia packs of one language are nested sizes, each holding every article of the smaller ones. In the catalog
they carry `"series"` and `"rank"` (1 the smallest; `CatalogAsset.series`, `PackSeries`):

| Series | Rank | Id | Name in the app | Articles | Size |
|---|---|---|---|---|---|
| `wiki-en` | 1 | `wiki-vital5-en-5500c-r2` | Essential | about 49,800 | 405 MB |
| `wiki-en` | 2 | `wiki-top500k-en-5500c-r2` | Encyclopedia 500k | 502,421 | 3.8 GB |
| `wiki-en` | 3 | `wiki-top1m-en-5500c-r2` | Encyclopedia 1M | 1,001,695 | 7.2 GB |
| `wiki-en` | 4 | `wiki-top2m-en-5500c-r2` | Encyclopedia 2M | 1,995,592 | 13.1 GB |
| `wiki-pt` | 1 | `wiki-core-pt-6000c-r2` | Essential | about 50,900 | 344 MB |
| `wiki-pt` | 2 | `wiki-all-pt-6000c-r2` | Encyclopedia | 989,446 | 4.3 GB |

The 500k, 1M and 2M packs are the most-read articles by pageviews, plus the Vital and extra articles of the 1M. The
packs over 2 GB are on Hugging Face only (no `fallbackUrl`). Knowledge shows one Wikipedia card per series, with the
sizes as choices (Size). When a bigger tier finishes downloading and a smaller one of its series is on the phone, BOAR
asks "Encyclopedia 1M already has everything in Essential. Remove Essential and free 405 MB?" (Remove / Keep both); it
never removes a pack by itself. Downloading a tier a bigger installed one covers says "Already covered by …" and asks
first. A tier's short name is `packs_<id>_tier` in `strings.xml`.

Any pack can be added, updated or removed later in Settings › Knowledge. You don't need anything below unless you want
to build a pack yourself.

## The catalog's packs

The catalog lists 25 packs (two of them, the Basic packs, hidden), all `"format": "sqlite-pack"` and all format 2 (below). Sizes are the catalog's
`sizeBytes`. The id follows the naming scheme `<corpus>-<scope>-<lang>-<depth>-<embed>` (boar-pack-builder
`docs/NAMING.md`); `r2` is the search model, granite-embedding-97m-multilingual-r2. The depth is the cap per article:
`5500c` and `6000c` for the encyclopedia packs, `topic` for the topic packs, whose caps differ by group of articles, as
set in their spec (`scripts/packs/topics/<topic>-<lang>.json`; most new articles 8,000 characters). `mixed-` packs have a notable share
of documents from sources other than Wikipedia; `law-lusophone-pt` holds official law texts.

| Id | Language | Size | Topic |
|---|---|---|---|
| `wiki-essential-en-5500c-r2` | EN | 8.5 MB | Encyclopedia: Basic (Vital Articles level 3), hidden |
| `wiki-essential-pt-6000c-r2` | PT | 8.7 MB | Encyclopedia: Basic in Portuguese, hidden |
| `wiki-vital5-en-5500c-r2` | EN | 405 MB | Encyclopedia: Essential (Vital Articles level 5) |
| `wiki-top500k-en-5500c-r2` | EN | 3.8 GB | Encyclopedia: 500k most read |
| `wiki-top1m-en-5500c-r2` | EN | 7.2 GB | Encyclopedia: 1M most read |
| `wiki-top2m-en-5500c-r2` | EN | 13.1 GB | Encyclopedia: 2M most read |
| `wiki-core-pt-6000c-r2` | PT | 344 MB | Encyclopedia: Portuguese core |
| `wiki-all-pt-6000c-r2` | PT | 4.3 GB | Encyclopedia: Portuguese, almost all |
| `wiki-arts-en-topic-r2` | EN | 143 MB | Arts, literature & music |
| `wiki-arts-pt-topic-r2` | PT | 70 MB | Arts, literature & music |
| `wiki-business-en-topic-r2` | EN | 30 MB | Business & money |
| `wiki-business-pt-topic-r2` | PT | 13 MB | Business & money |
| `mixed-business-en-topic-r2` | EN | 51 MB | Business & money: Crypto (Bitcoin and Ethereum specs, ethereum.org, Wikipedia) |
| `mixed-farming-en-topic-r2` | EN | 56 MB | Farming & gardening |
| `mixed-food-pt-topic-r2` | PT | 8.9 MB | Food & cooking |
| `wiki-geography-en-topic-r2` | EN | 89 MB | Geography & countries |
| `wiki-geography-pt-topic-r2` | PT | 86 MB | Geography & countries |
| `wiki-history-en-topic-r2` | EN | 127 MB | History |
| `wiki-history-pt-topic-r2` | PT | 50 MB | History |
| `mixed-home-diy-en-topic-r2` | EN | 51 MB | Home & DIY |
| `law-lusophone-pt-topic-r2` | PT | 8.9 MB | Law & citizenship |
| `wiki-nature-en-topic-r2` | EN | 35 MB | Nature: animals & plants |
| `wiki-nature-pt-topic-r2` | PT | 16 MB | Nature: animals & plants |
| `mixed-school-en-topic-r2` | EN | 16 MB | School subjects |
| `mixed-school-pt-topic-r2` | PT | 4.4 MB | School subjects |
| `wiki-sports-en-topic-r2` | EN | 59 MB | Sports |
| `wiki-sports-pt-topic-r2` | PT | 30 MB | Sports |
| `mixed-survival-en-topic-r2` | EN | 35 MB | Survival & preparedness |
| `wiki-vida-pratica-pt-topic-r2` | PT | 7.8 MB | Practical life |

## Pack formats

The app reads two formats. Both are one SQLite file with a `meta` table whose `format` is `boar-knowledge-pack`;
`Packs.packFormat` tells them apart.

- **Format 1**: a `chunks` table with each passage's text and int8 vector, and
  an FTS5 index `chunks_fts`. Built by `scripts/build-knowledge-pack.mjs`. No catalog pack uses it today; the app still
  reads one placed in its `corpus/` folder.
- **Format 2** (`meta.formatVersion` = `2`, opened by `WikiPack`): article text in zstd-compressed `blocks`,
  `articles`, `chunks` (offsets into the text), a contentless FTS5 index `fts` (title, section, body), `redirects`,
  `df` (term counts), `lead_vecs` (an int8 vector of each article's lead) and, optionally, `chunk_vecs` (an int8 vector
  of every passage) and `article_meta` (per-article URL and licence). Every catalog pack is format 2 and has
  `chunk_vecs`.

A pack must record the app's search model in `meta.embeddingModelSha256`, or the app skips it without a message, since
its vectors wouldn't match the question's. A format-2 pack with no model recorded is still read.

## Building your own

You need a computer with Node.js and this repository, and an internet connection for the build (the phone stays
offline). The builders are in `scripts/`, with their own `scripts/package.json`. Run them from the repo root after
`npm --prefix scripts install`.

### The embedding tool (both builders)

Both builders embed with the app's search model, granite-embedding-97m-multilingual-r2 (`assets/models/embedding.gguf`,
downloaded and checksum-verified if missing), through llama.cpp's `llama-embedding` built from the app's own llama.cpp
submodule (`BOAR_LLAMA_EMBEDDING=/path/to/llama-embedding`; `scripts/lib/embedding.mjs` stops without it).
`node-llama-cpp`'s bundled llama.cpp doesn't reproduce this model (cosine 0.90), the submodule's does (0.9999). To
build it once, from the repo root (needs the submodules, CMake and a C++ compiler for your computer, not the NDK):

```bash
cmake -S android-native/engine/src/main/cpp/llama.cpp -B build/llama-host \
  -DCMAKE_BUILD_TYPE=Release -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_TESTS=OFF
cmake --build build/llama-host --target llama-embedding -j
export BOAR_LLAMA_EMBEDDING=$PWD/build/llama-host/bin/llama-embedding
```

Build it again when the submodule's commit changes.

### Large packs and topic packs (format 2): the catalog's packs

The shipped packs come from `scripts/build-wiki-pack.mjs` (Node 23.8 or later, for zstd in `node:zlib`). It reads
FineWiki parquet shards (or JSONL files of `{page_id, title, text}`), plus Wikipedia's redirects and page index, and
writes a format-2 pack with `lead_vecs`. `--help` lists every option. The ones the catalog's packs use:

- `--lang pt`: a Portuguese pack (`ptwiki` sources, a keyword index without the English stemmer, `meta.language`).
- `--select FILE`: only these articles (one page id per line), with an optional per-article skip and cap.
- `--cap-chars N`: cut each article at N characters at a paragraph boundary (5,500 for the English cores, 6,000 for the
  Portuguese core, as their ids say).
- `--manifest FILE`, `--notice FILE`, `--license TEXT`: non-Wikipedia documents and their sources and licences.
- `--reuse-vectors PACK`: take lead vectors from an earlier pack instead of embedding them again.

The article lists and the other sources come from helper scripts, each documented in its header:

- `scripts/core-pack-titles.mjs`: the Encyclopedia cores' lists. EN is the Vital Articles level 5. PT is
  pt.wikipedia's own articles: the Vital Articles' Portuguese pages, featured and good articles, a Lusophone layer
  (`scripts/packs/lusophone-*.txt` through `scripts/category-titles.mjs`) and steadily popular pages.
- `scripts/topic-pack-titles.mjs`: a topic pack's list from a spec in `scripts/packs/topics/<topic>-<lang>.json`. An
  article the core already holds contributes only the text past the core's cap.
- `scripts/fetch-topic-sources.mjs` (specs in `scripts/packs/topics/sources/`) and `scripts/fetch-law-pt.mjs`: the
  non-Wikipedia documents of the `mixed-` packs and the law pack, as JSONL shards and a manifest.

`build-wiki-pack.mjs` here does not write `chunk_vecs`. The passage vectors come from the same builder in the
boar-pack-builder repository ([sopa-agency/boar-go-pack-builder](https://github.com/sopa-agency/boar-go-pack-builder)),
with `--chunk-vecs` (or `--add-chunk-vecs` on a finished pack) and `--embed-server`, which embeds on a GPU through
llama-server. That repository also has BOAR Go Pack, a terminal wizard that builds a Wikipedia pack (`make start`;
its `docs/GOPACK.md`). Without `chunk_vecs` a pack still works, but the search falls back to the older ranking for
every pack (see V24 below).

### A small pack from the Wikipedia API (format 1)

`scripts/build-knowledge-pack.mjs` builds a format-1 pack from article introductions, with no dump to download:

```bash
npm --prefix scripts run pack:build                           # Wikipedia Vital Articles level 5 (~50k articles, ~2-3 hours)
npm --prefix scripts run pack:build -- --level 4              # level 4 (~10k articles, ~30 minutes)
npm --prefix scripts run pack:build -- --titles my.txt        # your own list: one Wikipedia article title per line
npm --prefix scripts run pack:build -- --limit 200            # a quick test build
npm --prefix scripts run pack:build -- --help                 # all options
```

`node scripts/build-knowledge-pack.mjs <options>` from the repo root does the same.

What it does:

1. Gets the list of titles: every article linked from Wikipedia's
   [Vital Articles](https://en.wikipedia.org/wiki/Wikipedia:Vital_articles) lists at the chosen level, or your own
   list.
2. Downloads each article's introduction through the Wikipedia API.
3. Splits the introductions into chunks of about 600 characters (at most 3 per article).
4. Embeds every chunk with the search model (above).
5. Writes one SQLite file with the chunks, an FTS5 keyword index and the embeddings (8-bit), plus metadata.

Every step is cached in `build/knowledge-pack/<id>/`, so if the build stops you can run the same command again and it
continues where it left off.

The result:

```
build/knowledge-pack/<id>.sqlite        the pack
build/knowledge-pack/<id>.sqlite.json   its size, SHA-256, article and chunk counts
```

A format-1 pack has no `chunk_vecs`, but it doesn't turn V24 off: that check looks only at format-2 packs.

Wikipedia text is CC BY-SA 4.0; keep the attribution if you share a pack.

## Putting a pack on your phone

**For testing, over USB** (a debuggable build of BOAR, USB debugging on; the debug
build's application id is `team.sopa.boar.debug`):

```bash
npm --prefix scripts run pack:push -- build/knowledge-pack/<id>.sqlite --package team.sopa.boar.debug
```

It copies the file into the app's storage and verifies it. BOAR searches any valid pack in its `corpus/` folder, as
`local-<name>`, no code changes needed. The app reads the folder once per process (`BoarServices.packs`) and again
after a pack is downloaded or removed in the app, so restart the app (force-stop it) to pick up a pushed pack.

**For everyone who installs your build**, add it to the catalog so the app can
download it:

1. Upload the `.sqlite` file somewhere public (files over 100 MB can't go in the git repository itself). BOAR's own
   packs go to the Hugging Face dataset `BOAR-App/boar-knowledge-packs` (`sourceUrl`) and the GitHub release
   `knowledge-packs` (`fallbackUrl`).
2. Add an entry to `models` in `android-native/app/src/main/assets/boar-data/catalog.json` with
   `"kind": "corpus"`, `"format": "sqlite-pack"`, `"filename": "corpus/<id>-<edition>.sqlite"`, its `"language"`,
   the `sourceUrl`, and the size and SHA-256 from the `.json` summary (the
   `wiki-vital5-en-5500c-r2` entry is an example). The id is the pack's name in the naming scheme
   (`<corpus>-<scope>-<lang>-<depth>-<embed>`, boar-pack-builder `docs/NAMING.md`), and the file, `filename`, `sourceUrl`
   and `fallbackUrl` all use the id + its edition + `.sqlite` (`<id>-2026.12.sqlite`; see
   [Editions and updates](#editions-and-updates)). Its title and description in English and Portuguese goes in `strings.xml`
   (`packs_<id>_label` and `packs_<id>_description`, `-` written `__`); the catalog `label` and `description` are the
   English fallback.
3. To offer it in the setup wizard, add its id to a tier's `corpusPackIds` (`tiers` in the same file), or to
   `corpusPackIdsByLanguage`, the whole list for the users of one language, in place of `corpusPackIds` (the
   Essential's `"pt"`: the Portuguese core, without the English Vital Articles).
   A pack in a tier also records the search model it was embedded with, `"embeddingModelSha256"` (the pack's
   `meta.embeddingModelSha256`), and it must be the catalog's search model: the app skips a pack built with another
   one, so setup would download it for nothing (`EssentialPackTest` checks this).

## How the app manages packs

- **Setup** downloads the packs of the tier picked (`tiers` in the catalog), for the setup language:
  `corpusPackIdsByLanguage` replaces a tier's list for one language (a Portuguese user's Encyclopedia is Essential and
  the Portuguese core). Below the packages, **Add topics** lists the topic packs of that language as pills, title only;
  the picked ones download with the package and count in the install size (`PackTopic.offered`).
- **A failed download** doesn't stop the others; all failures show at the top of the download, with Try again. Once
  something failed, Open BOAR turns on: setup keeps going under the chat, a banner says where it is, and BOAR doesn't
  answer until setup finishes. Out of space, setup stops and offers to go back to the packages.
- **Knowledge** (Settings › Knowledge) lists every catalog pack with its language chip, size and licence, filtered by
  Language (All, PT, EN) and by one or more Topics. A pack downloads, updates or is removed from its card. The
  Wikipedia tiers of a language share one card, with the sizes as choices ([Wikipedia tiers](#wikipedia-tiers)). A
  hidden pack shows only while it's on the phone.
- **Topics** come from the id (`<scope>-<topic>-<lang>-<depth>-<embed>`): `wiki-arts-en-topic-r2` is `arts`; Essential,
  the Wikipedia tiers and the Portuguese core are one topic, Encyclopedia (`PackTopic`).
- **Imported packs** (any other `.sqlite` in `corpus/`) are searched too, as `local-<name>`; an edition of a catalog
  pack is never read as one.

## Editions and updates

A pack's file name carries its edition: `<id>-<YYYY.MM>.sqlite`, for example `wiki-arts-en-topic-r2-2026.12.sqlite`.
The id stays the same across editions (it names the pack in tiers, titles and descriptions); the edition names one
build of it. **A published edition never changes**: a rebuild is always a new edition, a new file.

### Publishing a new edition

1. Rebuild the pack (same id, same search model), then name the file `<id>-<YYYY.MM>.sqlite` with the month of the
   build. One edition per pack per month: a second rebuild in the same month waits for the next month's name, since a
   published name is never reused.
2. Upload it under that name to both places: the Hugging Face dataset `BOAR-App/boar-knowledge-packs` and the GitHub
   release `knowledge-packs`. Leave the older edition's files where they are: phones on an older app still download it.
3. In `catalog.json`, change the pack's `filename`, `sourceUrl` and `fallbackUrl` to the new name, and its `sizeBytes`
   and `sha256` to the new file's (from its `.json` summary). Don't change the id.
4. Run the engine tests: `PackUpdateTest` checks every pack carries an edition in its file and upload names, and
   `PackIdsTest` that the names follow the id.
5. Release the app. The new edition reaches phones with the new app version: the catalog is inside the APK, there's no
   catalog download.

### What the phone does

| On the phone | What BOAR shows and does |
|---|---|
| The catalog's edition, verified | Installed. |
| An older edition of the pack (`<id>.sqlite` or `<id>-<older>.sqlite`) | Searched as before. Knowledge: "Update available · <size>". |
| The catalog's file name, but verified with another hash | The same: searched, "Update available". |
| Nothing | Download. |

- Nothing updates by itself: the user taps Update (Wi-Fi and storage as for any download).
- An update downloads beside the old file (a new edition's own name, or `<file>.update` for a changed hash) and is
  verified by its SHA-256 first. Only then does it take the old one's place and the older edition is deleted, with its
  record in `integrity.json`. A failed or stopped update leaves the old pack working.
- An update is never resumed into the old file: a partial file is only ever the same edition's.
- Code: `PackEdition` (names), `AssetStore.status` (outdated), `AssetStore.download` (beside, verify, replace),
  `BoarServices.scanPacks` (searches the older edition until then).

## How the app searches a pack

`Retriever.retrieve` searches the built-in knowledge base and every installed pack for each question. A pack that
fails is skipped. In outline:

1. **Keyword candidates.** A format-1 pack takes up to 400 FTS5 candidates (`Packs.PACK_CANDIDATES`) and compares only
   those with the question's embedding. A format-2 pack (`WikiPack.searchDetailed`) first takes the articles the
   question names (a title or a redirect), lead first, then its best sections. Then it ranks up to 80 keyword hits with
   BM25 (title weighted double, plus a small popularity prior from page views), at most 2 per article. With the r2
   search model, the 30 articles whose lead vectors are closest to the question join that list (`MEANING_POOL`), and a
   keyword hit whose article's lead is far from the question is dropped. Comparing a question against every passage of
   a large pack would take seconds on the phone, so candidates come from keywords and lead vectors first.
   The lead vectors are read once, on the app's warm-up. A pack's are kept in memory up to 64 MB (`LEAD_HEAP_MAX`, the
   Encyclopedia's 50,000 leads are 19 MB). A larger pack's (a million leads are 380 MB, more than the app's whole Java
   heap) go once into a file in the app's cache folder (`cache/pack-leads/`), which the search maps and scans a block
   at a time; a new edition of the pack writes a new file.
2. **The question's language first** (`PackLanguageOrder`). When packs in more than one language are installed
   (format 2, by `meta.language`), the packs in the question's language are searched first. Another language's hits
   only fill the places left, and its packs aren't searched at all when the question's language already fills them.
3. **English names for a Portuguese question.** When the question reads as Portuguese, a second search runs with the
   English article names it mentions (the lexicon `assets/lexicon/pt-en.json`, `PtLexicon`), and a standard's number
   (EIP-1559, BIP-32) first. Those hits lead the merged list, still after the question's own language's packs.
4. **V24 rerank** (`PassageRerank`). When every installed format-2 pack has `chunk_vecs` from the app's search model,
   the search takes 24 passages (`POOL`) and keeps the best few by the cosine of each passage's stored vector to the
   question. Only the question is embedded; the passage vectors are read by primary key. Passages without a stored
   vector go after the scored ones. If any format-2 pack lacks `chunk_vecs`, the search keeps its older ranking.
5. **At most 2 passages per article, across packs** (`PassageRerank.capPerArticle`, `MAX_PER_ARTICLE`). The same
   article (same title) in several packs could fill every source and push out the one with the answer. Passages over
   the cap only fill places nothing else takes, and another language's passages still come last.
6. **Nothing relevant** (`NothingRelevant`). If the question has a word that no passage of any installed format-2 pack
   contains, and nothing the search found spells it closely (a typo), the search returns no passages. The answer then
   gets a note that the library has nothing on it, naming the word, with first-aid wording for a health question. It
   applies only when a pack in the question's language is installed and that language's packs hold at least 10,000
   articles (`MIN_ARTICLES`). Not in Personal Files, and not for questions about BOAR.

## Licences and notices

Every pack carries its licence, sources and notice in its `meta` table, and the app shows them in About › Licence and
sources. What a pack must carry, and which content is not offered (WikEM, ENEM): [LICENSES.md](LICENSES.md).
