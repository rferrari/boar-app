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
   `"kind": "corpus"`, `"format": "sqlite-pack"`, `"filename": "corpus/<id>.sqlite"`,
   the `sourceUrl`, and the size and SHA-256 from the `.json` summary (the
   `wiki-vital5-en-5500c-r2` entry is an example). The id is the pack's name in the naming scheme
   (`<corpus>-<scope>-<lang>-<depth>-<embed>`, boar-pack-builder `docs/NAMING.md`), and the file, `filename`, `sourceUrl`
   and `fallbackUrl` all use the id + its edition + `.sqlite` (`<id>-2026.12.sqlite`). A rebuilt pack is a new edition, a
   new file name: a published edition never changes. On the phone the older edition keeps working, Knowledge offers
   "Update available", and the old file goes once the new one is verified (`PackEdition`, `AssetStore`). A file whose
   hash changed under the same name is treated the same way: it downloads beside the old one and replaces it once
   verified, never resumed into it. Its description in English and Portuguese goes in `strings.xml`
   (`packs_<id>_description`, `-` written `__`); the catalog `description` is the English fallback.
3. To offer it in the setup wizard, add its id to a tier's `corpusPackIds` (`tiers` in the same file), or to
   `corpusPackIdsByLanguage`, the whole list for the users of one language, in place of `corpusPackIds` (the
   Encyclopedia's `"pt"`: Essential and the Portuguese core, without the English core).
   A pack in a tier also records the search model it was embedded with, `"embeddingModelSha256"` (the pack's
   `meta.embeddingModelSha256`), and it must be the catalog's search model: the app skips a pack built with another
   one, so setup would download it for nothing (`EssentialPackTest` checks this).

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
