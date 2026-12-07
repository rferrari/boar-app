---
name: boar-pack
description: Build a BOAR knowledge pack (Wikipedia articles, a keyword index and embeddings in one SQLite file), put it on a phone and share it. Use when asked for a new pack, a bigger or custom library, or to check a pack the app ignores.
---

# Building a knowledge pack

Full guide: `docs/KNOWLEDGE_PACKS.md`. The builder is Node tooling in `scripts/`, separate from the app build. Run
everything from the repo root.

## 1. Build

```bash
npm --prefix scripts install                                     # once
npm --prefix scripts run pack:build -- --limit 20 --id test-pack # a quick check that the pipeline works
npm --prefix scripts run pack:build -- --level 4                 # Vital Articles level 4 (~10k articles, ~30 min)
npm --prefix scripts run pack:build                              # level 5 (~50k articles, 2-3 hours)
npm --prefix scripts run pack:build -- --titles my.txt           # your own list, one Wikipedia title per line
npm --prefix scripts run pack:build -- --help                    # every option
```

- Every step is cached in `build/knowledge-pack/<id>/`. If a build stops, run the same command again and it
  continues. Run long builds in the background.
- The result: `build/knowledge-pack/<id>.sqlite`, plus `<id>.sqlite.json` with its size, SHA-256 and article and
  chunk counts.
- An embedding warning that tokenizing and detokenizing "resulted in a different text" is expected for this model.

## 2. The embedding model must match

Packs are embedded with the app's own search model, `assets/models/embedding.gguf` (granite-embedding-97m-multilingual-r2,
sha256 `bf3cc111…`), through `llama-embedding` from the app's llama.cpp submodule (`BOAR_LLAMA_EMBEDDING`). The builder
downloads the model if it's missing and checks it by SHA-256. **The app skips a pack built with any other model, silently:**
no error, no log line. If the app ignores your pack, check this first.

The builder stops when `BOAR_LLAMA_EMBEDDING` isn't set. Build `llama-embedding` for this computer (not the NDK) from the
repo root, once and again whenever the submodule's commit changes:

```bash
cmake -S android-native/engine/src/main/cpp/llama.cpp -B build/llama-host \
  -DCMAKE_BUILD_TYPE=Release -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_TESTS=OFF
cmake --build build/llama-host --target llama-embedding -j
export BOAR_LLAMA_EMBEDDING=$PWD/build/llama-host/bin/llama-embedding
```

## 3. Try it on a phone

Over USB, on a debuggable build (USB debugging on; a debug build's id is `team.sopa.boar.debug`):

```bash
npm --prefix scripts run pack:push -- build/knowledge-pack/<id>.sqlite --package team.sopa.boar.debug
```

It copies the pack into the app's `corpus/` folder and verifies it. BOAR uses it from the next question. To check:
- ask about an article that's only in your pack;
- the answer's sources should name it.

## 4. Share it

- **Never commit a `.sqlite` pack to git.** Upload it as a release asset, or anywhere public.
- For everyone who installs your build, add an entry to `models` in
  `android-native/app/src/main/assets/boar-data/catalog.json`. The `wiki-vital5-en-5500c-r2` entry is the example (id = file name, boar-pack-builder `docs/NAMING.md`):
  - `"kind": "corpus"`, `"format": "sqlite-pack"`, `"filename": "corpus/<id>.sqlite"`;
  - `sourceUrl`;
  - the size and SHA-256 from the `.json` summary.
- To offer it in setup, add its id to a tier's `corpusPackIds` (`tiers`, same file).
- Wikipedia text is CC BY-SA 4.0: keep the attribution when you share a pack.

## What the builder can't do

- `pack:build` builds from **Wikipedia only**: the Vital Articles lists, or titles you give it.
  - `scripts/build-wiki-pack.mjs` makes larger packs (format 2) from Wikipedia dumps and Wikivoyage. See its header.
  - The places builders (`docs/POI_PACKS.md`) make packs the 2.x app doesn't search yet.
  - Any other source isn't supported.
- **Your own documents don't need a pack.** In the app, import them into a collection (the Knowledge screen) and ask
  about them with the Local Files style. They're indexed on the phone.
