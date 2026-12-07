# Knowledge packs

BOAR answers from an offline knowledge base on the phone. It always has the small
built-in one (300 short articles in the APK, plus 5,000 Wikipedia-derived ones that
setup downloads). A **knowledge pack**
adds many more articles in one ready-made file: text, a keyword search index and
embeddings, all built on a computer so the phone doesn't have to index anything.

## Using the ready-made pack

Setup downloads the Wikipedia Vital Articles pack (`wiki-vital5-en-5500c-r2`, about 405 MB, from
the GitHub release `knowledge-packs`) as part of the Encyclopedia package, plus the Portuguese core
(`wiki-core-pt-6000c-r2`, about 344 MB) for a Portuguese user. Setup
recommends the Encyclopedia when the phone has room. With the smaller Essential package, get it later in
Settings → Offline Knowledge Base (RAG). You don't need anything below unless you want a
bigger or custom pack.

## Building your own

You need a computer with Node.js and this repository, and an internet connection for
the build (the phone stays offline). The builder is in `scripts/`, with its own
`scripts/package.json`. Run everything from the repo root:

```bash
npm --prefix scripts install                                  # once
npm --prefix scripts run pack:build                           # Wikipedia Vital Articles level 5 (~50k articles, ~2-3 hours)
npm --prefix scripts run pack:build -- --level 4              # level 4 (~10k articles, ~30 minutes)
npm --prefix scripts run pack:build -- --titles my.txt        # your own list: one Wikipedia article title per line
npm --prefix scripts run pack:build -- --limit 200            # a quick test build
npm --prefix scripts run pack:build -- --help                 # all options
```

`node scripts/build-knowledge-pack.mjs <options>` from the repo root does the same.

What the builder does:

1. Gets the list of titles: every article linked from Wikipedia's
   [Vital Articles](https://en.wikipedia.org/wiki/Wikipedia:Vital_articles) lists
   at the chosen level, or your own list.
2. Downloads each article's introduction through the Wikipedia API.
3. Splits the introductions into chunks of about 600 characters (at most 3 per
   article).
4. Embeds every chunk with the same search model the app uses, granite-embedding-97m-multilingual-r2
   (`assets/models/embedding.gguf`, downloaded and checksum-verified if missing), through llama.cpp's
   `llama-embedding` built from the app's own llama.cpp submodule (`BOAR_LLAMA_EMBEDDING=/path/to/llama-embedding`;
   the builder stops without it). `node-llama-cpp`'s bundled llama.cpp doesn't reproduce this model (cosine 0.90),
   the submodule's does (0.9999). To build it once, from the repo root (needs the submodules, CMake and a C++
   compiler for your computer, not the NDK):

   ```bash
   cmake -S android-native/engine/src/main/cpp/llama.cpp -B build/llama-host \
     -DCMAKE_BUILD_TYPE=Release -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_TESTS=OFF
   cmake --build build/llama-host --target llama-embedding -j
   export BOAR_LLAMA_EMBEDDING=$PWD/build/llama-host/bin/llama-embedding
   ```

   Build it again when the submodule's commit changes.
5. Writes one SQLite file with the chunks, an FTS5 keyword index and the
   embeddings (8-bit), plus metadata.

During embedding, `node-llama-cpp` may warn that tokenizing and detokenizing the
model "resulted in a different text". That's expected for this model (its
tokenizer lowercases text) and doesn't affect the embeddings.

Every step is cached in `build/knowledge-pack/<id>/`, so if the build stops you
can run the same command again and it continues where it left off.

The result:

```
build/knowledge-pack/<id>.sqlite        the pack
build/knowledge-pack/<id>.sqlite.json   its size, SHA-256, article and chunk counts
```

Wikipedia text is CC BY-SA 4.0; keep the attribution if you share a pack.

## Putting a pack on your phone

**For testing, over USB** (a debuggable build of BOAR, USB debugging on; the debug
build's application id is `team.sopa.boar.debug`):

```bash
npm --prefix scripts run pack:push -- build/knowledge-pack/<id>.sqlite --package team.sopa.boar.debug
```

It copies the file into the app's storage and verifies it. BOAR uses any valid
pack in its `corpus/` folder from the next question on, no code changes needed.

**For everyone who installs your build**, add it to the catalog so the app can
download it:

1. Upload the `.sqlite` file somewhere public, for example as a GitHub Release
   asset (files over 100 MB can't go in the git repository itself).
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
   Encyclopedia's `"pt"`: Essential and the Portuguese core, without the English core).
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
  answer until setup finishes. Out of space, setup stops and offers a smaller package.
- **Knowledge** (Settings › Knowledge) lists every catalog pack with its language chip, size and licence, filtered by
  Language (All, PT, EN) and by one or more Topics. A pack downloads, updates or is removed from its card.
- **Topics** come from the id (`<scope>-<topic>-<lang>-<depth>-<embed>`): `wiki-arts-en-150kc-r2` is `arts`; Essential,
  the Vital Articles and the Portuguese core are one topic, Encyclopedia (`PackTopic`).
- **Imported packs** (any other `.sqlite` in `corpus/`) are searched too, as `local-<name>`; an edition of a catalog
  pack is never read as one.

## Editions and updates

A pack's file name carries its edition: `<id>-<YYYY.MM>.sqlite`, for example `wiki-arts-en-150kc-r2-2026.12.sqlite`.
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

For each question, the pack's keyword index picks up to 400 candidate chunks, and
only those are compared with the question's embedding. The results are merged
with the built-in knowledge base, keeping at most 2 chunks per article so one
article can't crowd out another topic. Comparing a question against every
embedding in a 100k-chunk pack would take seconds on the phone, so candidates
come from keywords first. A pack built with a different embedding model is
skipped without a message, since its embeddings wouldn't match the app's.

## Licences and notices

Every pack carries its licence, sources and notice in its `meta` table, and the app shows them in About › Licence and
sources. What a pack must carry, and which content is not offered (WikEM, ENEM): [LICENSES.md](LICENSES.md).
