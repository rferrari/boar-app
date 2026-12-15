# Models, indexes, and datasets

This file documents every offline asset BOAR 2.0 (the native Android app in
`android-native/`) ships with or downloads, per the bounty's "clearly document the
models, datasets, indexes, and other resources used" requirement.

Every model and pack is an entry in
`android-native/app/src/main/assets/boar-data/catalog.json`, with its source URL (Hugging
Face URLs pinned to a commit), size, SHA-256 and license.

## Answer models

| Model | Params | Quant | Size | License | In the app |
|---|---|---|---|---|---|
| [Qwen3-4B-Instruct-2507](https://huggingface.co/unsloth/Qwen3-4B-Instruct-2507-GGUF) | 4B dense | Q4_K_M | 2.50 GB | Apache-2.0 | Setup default on 12 GB phones, outside Portuguese: "Recommended · best answers" |
| [LFM2.5-8B-A1B](https://huggingface.co/LiquidAI/LFM2.5-8B-A1B-GGUF) | 8B mixture of experts, about 1B active | Q4_K_M | 5.16 GB | LFM Open License v1.0 | On 12 GB phones: "Recommended · fast" |
| [Qwen3-1.7B](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF) | 1.7B dense, thinking off | Q4_K_M | 1.11 GB | Apache-2.0 | Setup default on phones under 12 GB, outside Portuguese: "Recommended · light" |
| [LFM3-1.7B-BR](https://huggingface.co/bartowski/fabriciocarraro_LFM3-1.7B-BR-GGUF) ([Fabrício Carraro](https://huggingface.co/fabriciocarraro/LFM3-1.7B-BR), from Liquid AI's LFM3-1.7B) | 1.7B, tuned for Brazilian Portuguese | Q4_K_M | 1.12 GB | LFM Open License v1.0 | Setup default for Portuguese, on every phone (since 2.2). Needs llama.cpp with `lfm3` (BOAR's from Dec 8 2026) |
| [Qwen2.5-1.5B-Instruct](https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF) | 1.5B dense | Q4_K_M | 0.99 GB | Apache-2.0 | Listed; the earlier compact model |
| [Ling-3.0-tiny](https://huggingface.co/bartowski/Ling-3.0-tiny-GGUF) ([inclusionAI](https://huggingface.co/inclusionAI/Ling-3.0-tiny)) | 7.9B mixture of experts, about 1.3B active | Q4_0 | 4.62 GB | MIT | Listed, no badge; an option for 12 GB phones |
| [Gemma 4 E4B](https://huggingface.co/google/gemma-4-E4B-it-qat-q4_0-gguf) | about 4B effective | QAT Q4_0 | 5.15 GB | Apache-2.0 | Listed, no badge |
| [Qwen2.5-7B-Instruct](https://huggingface.co/bartowski/Qwen2.5-7B-Instruct-GGUF) | 7B dense | Q4_K_M | 4.68 GB | Apache-2.0 | Listed, no badge |
| [Phi-3.5-mini-instruct](https://huggingface.co/bartowski/Phi-3.5-mini-instruct-GGUF) | 3.8B dense | Q4_K_M | 2.39 GB | MIT | Hidden from the catalog |

For a Portuguese setup, `SetupModel.recommended` picks LFM3-1.7B-BR first, on any phone it fits; RAM decides only
for the other languages. The 12 GB line is a RAM reading: Android reports about 10.7 GB on a 12 GB phone and
about 7.3 GB on an 8 GB phone, so setup recommends the 4B when it reads 10 GiB or more
(`SetupModel.recommended` in
`android-native/engine/src/main/java/team/sopa/boar/engine/models/SetupModel.kt`). The
user can pick another model in setup or later in the Model Catalog.

All answer models run through llama.cpp (BOAR's own JNI build, `libboar_engine.so`) on
the phone's CPU. Only one answer model is loaded at a time. Switching models releases the
previous one before the next loads.

The catalog descriptions carry no speeds or dates. Measured numbers live in the
evaluation files, with their phone and date (see the history section at the end).

### Boar Labs models

Builds with `EXPERIMENTAL_FEATURES=true` add the models of some labs. They download only
when the user asks:

| Lab | Model | Size | Notes |
|---|---|---|---|
| Big Boar | Qwen3.6-35B-A3B, UD-Q2_K_XL | 12.3 GB | Runs on BigMoeOnEdge, which keeps the always-used weights in memory and reads each word's experts from storage. Download it in the app or copy it over USB. |
| Boar Designer | stable-diffusion.cpp image model | 0.68 GB | Draws a picture from an answer. |
| Boar Wisp | OLMoE-1B-7B on colibri | not in the catalog | In review. |

## Search (embedding) model

**[granite-embedding-97m-multilingual-r2](https://huggingface.co/ibm-granite/granite-embedding-97m-multilingual-r2)**
(IBM, Apache-2.0), converted to GGUF Q8_0 with the llama.cpp submodule's converter and hosted on the GitHub release
`knowledge-packs` (`granite-embedding-97m-multilingual-r2-Q8_0.gguf`, 115 MB, sha256 `bf3cc111…`). 97M parameters,
384 dimensions, CLS pooling, no query or passage prefix; the app reads at most 512 tokens per text. Setup always
downloads it. Knowledge packs must be embedded with this exact file (checked by SHA-256), or the app ignores them.
Its similarity floors are its own (`SearchModelFloors.GRANITE_R2`), picked by that SHA-256.

Memory: about 186 MB resident once loaded, and about 200 MB after a 512-token text (bge-small, the 2.x model: 43 and
56 MB). Older llama.cpp also kept a logits buffer of vocabulary × tokens × 4 bytes, about 350 MB for r2's
180,000-token vocabulary; llama.cpp leaves that buffer out for a pooled embeddings context since BOAR's Dec 2026 update
(BOAR patched it at build time before, `engine/src/main/cpp/llama-patches.cmake`).

## Local knowledge base and retrieval index

- **Lexical**: SQLite FTS5 (`chunks_fts`). See
  `android-native/engine/src/main/java/team/sopa/boar/engine/rag/KnowledgeBase.kt`.
- **Semantic**: brute-force cosine search over stored float32 embeddings
  (`chunk_embeddings`). This is fast enough at the scale a phone holds. An ANN index
  (for example quantized HNSW) is future work, only if corpus size makes brute force
  too slow.
- **Built-in corpus**: `assets/corpus/corpus.json`, 300 short articles: about 58 curated
  summaries on AI and systems topics (MoE, quantization, RAG, BM25, mmap, transformers)
  plus Wikipedia (CC BY-SA 4.0) articles across science, history, geography, biology
  and economics. Built by `scripts/build-corpus.mjs` and
  `scripts/build-corpus-tier.mjs` on a dev machine. Its embeddings are computed on the
  phone at first launch (`SeedCorpus.kt`), so they always match the shipped search model.
- **Attribution**: each stored chunk keeps a `source` link to its origin article
  (`https://en.wikipedia.org/wiki/<Title>`), shown as a citation under the answer.

## Knowledge packages in setup

Setup offers two packages (`SetupViewModel.kt`). All download the search model and the
chosen answer model. They differ in the knowledge they add:

| Package | Catalog tier | Knowledge | Extra download |
|---|---|---|---|
| Essential | `essential` | the Wikipedia Vital Articles pack (`wiki-vital5-en-5500c-r2`, about 49,800 whole articles up to 5,500 characters); for a Portuguese user the Portuguese core (`wiki-core-pt-6000c-r2`, about 50,900 articles up to 6,000 characters) in its place | about 405 MB (Portuguese: about 344 MB) |
| Encyclopedia | `encyclopedia` | the million most-read English articles (`wiki-top1m-en-5500c-r2`, 1,001,695); for a Portuguese user `wiki-all-pt-6000c-r2` (989,446) | about 7.2 GB (Portuguese: about 4.3 GB) |

Setup recommends Essential when it fits in the free space. Without room for it, setup says how much to free, or goes
on without a library (the models alone; BOAR answers from the 300 built-in topics and the user's files). It never picks
the Encyclopedia for the user: the 1M packs are an option. In Knowledge the English Wikipedia also comes as 500k
(3.8 GB) and 2M (13.1 GB), the Wikipedia tiers ([KNOWLEDGE_PACKS.md](KNOWLEDGE_PACKS.md#wikipedia-tiers)). The packs download from the Hugging Face dataset
[`BOAR-App/boar-knowledge-packs`](https://huggingface.co/datasets/BOAR-App/boar-knowledge-packs), named
`<catalog id>-<edition>.sqlite`. Packs up to 2 GB also have a copy on the GitHub release
[`knowledge-packs`](https://github.com/rferrari/boar-app/releases/tag/knowledge-packs) as a fallback; the two
Encyclopedia packs (and the 500k and 2M) are bigger than a GitHub asset can be, so they are on Hugging Face only.
How it is built: [KNOWLEDGE_PACKS.md](KNOWLEDGE_PACKS.md).

The Basic pack (the old Essential) left setup on Dec 12, 2026; it stays in the catalog as hidden, so a phone that has
it keeps it. It holds
the 1,000 titles of the old `corpus-standard` set, as full articles (cut at 5,500 characters,
like the Encyclopedia core), built with `scripts/build-wiki-pack.mjs --select`; the titles
FineWiki doesn't have (disambiguation pages, lists) keep the set's introduction. It is a release
asset of the `knowledge-packs` tag, embedded with the catalog's search model. The old JSON sets
(`corpus-standard.json`, `corpus-full.json`) stay in `assets/corpus/` for the engine's tests only:
the app neither ships nor downloads them, and `corpus-full` (4,000 random articles) is gone.

**Scope note**: the English Encyclopedia is the million most-read articles, not the whole English
Wikipedia. Its lead vectors are scanned in full on every search (about 3 s on our test phone with the
Portuguese 1M pack, Dec 8; the 2M pack has twice as many); a faster search is BOAR-159. More packs can be added
within the 50 GB storage budget without changing how retrieval works.

## Language scope

The app's interface is in English and Portuguese. The search model (granite r2) is
multilingual, but the catalog's knowledge packs are English. Questions in other languages reach an English
library, and their retrieval quality has not been evaluated.

## Deep Research: scope note

Deep Research (Settings → How BOAR answers, or the style button in the chat;
`android-native/engine/src/main/java/team/sopa/boar/engine/answer/DeepResearch.kt`)
breaks a question into at most 3 sub-questions, searches and reads sources for each,
then writes one answer. These are several sequential calls on the same loaded model,
not several models running at once. It is slower than a normal reply.

## Memory hints in the catalog

The app reads the phone's total RAM, and the Model Catalog
(`android-native/engine/src/main/java/team/sopa/boar/engine/models/Compatibility.kt`)
shows a rough compatibility hint before a download, estimated as the file size × 1.15
for context overhead. It is an approximation, not a guarantee. A model whose load closes
the app is not loaded again on its own the next time (`LoadGuard.kt`); the chat offers to
try again, and a second close makes the next try keep the mapped file (less app memory). Models beyond the catalog can be found on Hugging Face from
the app ([USING.md](USING.md), "Finding more models").

## Chat history and conversation memory

Chats are stored locally in SQLite
(`android-native/engine/src/main/java/team/sopa/boar/engine/chat/ChatStore.kt`) and listed
in the menu. With a PIN set, they are sealed with it. For long conversations,
`Summarize.kt` condenses older turns into a running summary and `HistoryBudget.kt` keeps
the latest exchanges within the prompt budget. Title generation and summaries are calls
on the same loaded model, after an answer finishes.

## Voice input

`android-native/app/src/main/java/team/sopa/boar/voice/VoiceInput.kt` uses only Android's
on-device speech recognizer (`createOnDeviceSpeechRecognizer`, Android 12 or later), so
the audio is recognized on the phone. Phones without an on-device recognizer (for
example GrapheneOS without a recognition service) get no microphone button. Typing
always works.

## Delivery: one-time first-run download

The APK carries no multi-GB assets. On first launch a mandatory setup downloads the
answer model, the search model and the chosen knowledge package. After setup, answering,
retrieval and your documents work without a network connection. A download that stops
resumes from where it stopped (HTTP Range). Other models download only when the user
taps Download in the Model Catalog, or adds one from a Hugging Face search.

The offline APKs carry the models and the pack inside them instead: Qwen3 1.7B (GitHub and
Hugging Face) or Qwen3 4B (Hugging Face only). See [USING.md](USING.md#the-offline-apk).

## Verification

Every catalog entry has a `sha256` and `sizeBytes`. `AssetStore`
(`android-native/engine/src/main/java/team/sopa/boar/engine/models/AssetStore.kt`) checks
the size, verifies the SHA-256 after a download and records verified files in
`files/integrity.json`. Files live in the app's `files/` folder under the catalog's
`filename`, the same layout as the 1.x app, so an upgrade keeps them.

## Measurements from the 2.x app

Medians per answer, from `node scripts/eval-summary.mjs` on the raw runs in
[evidence/](evidence/README.md). "First word" is the time until the answer starts; memory is
the app's peak during the run, in GiB. F3: POCO F3 (Snapdragon 870, 8 GB). X6: Xiaomi 2311DRK48G
(Dimensity 8300, 12 GB). App: `allNN` is a 2.0.0-rc3 development build.

| Model | Style | Median tok/s | Median time to first word | Peak memory | Run | Phone | App |
|---|---|---|---|---|---|---|---|
| Qwen3-0.6B | Succinct | 33.6 | 2.0 s | 1.59 GiB | `eval-2026-11-15T04-10-07-216Z` | F3 | all61 |
| Qwen3-0.6B | Detailed | 19.3 | 3.0 s | 1.51 GiB | `eval-2026-11-15T04-10-07-216Z` | F3 | all61 |
| Qwen3-1.7B | Succinct | 16.6 | 5.9 s | 2.75 GiB | `eval-2026-11-14T07-03-23-420Z` | F3 | all51 |
| Qwen3-1.7B | Succinct | 13.3 | 7.0 s | 2.71 GiB | `eval-2026-11-15T04-29-11-356Z` | F3 | all61 |
| Qwen3-1.7B | Detailed | 10.0 | 7.7 s | 2.72 GiB | `eval-2026-11-14T07-13-05-430Z` | F3 | all51 |
| Qwen3-1.7B | Detailed | 10.0 | 7.0 s | 2.89 GiB | `eval-2026-11-14T08-46-27-757Z` | F3 | all53 |
| Qwen3-1.7B | Detailed | 8.5 | 9.1 s | 2.75 GiB | `eval-2026-11-14T18-49-49-339Z` | F3 | all59 |
| Qwen3-1.7B | Detailed | 8.6 | 8.7 s | 1.76 GiB | `eval-2026-11-15T04-29-11-356Z` | F3 | all61 |
| Qwen3-4B-Instruct-2507 | Succinct | 7.1 | 16.1 s | 3.09 GiB | `eval-2026-11-14T07-03-23-420Z` | F3 | all51 |
| Qwen3-4B-Instruct-2507 | Detailed | 4.0 | 20.6 s | 3.16 GiB | `eval-2026-11-14T07-13-05-430Z` | F3 | all51 |
| Qwen3-4B-Instruct-2507 | Detailed | 3.9 | 18.0 s | 3.38 GiB | `eval-2026-11-14T08-46-27-757Z` | F3 | all53 |
| Qwen3-4B-Instruct-2507 | Detailed | 3.7 | 23.0 s | 3.11 GiB | `eval-2026-11-14T19-37-39-131Z` | F3 | all59 |
| Qwen3-4B-Instruct-2507 | Detailed | 4.7 | 13.6 s | 5.60 GiB | `eval-2026-11-28T00-16-46-988Z` | X6 | 2.1.0 |
| Llama 3.2 3B Instruct | Succinct | 9.1 | 7.7 s | 4.57 GiB | `eval-2026-11-27T23-03-46-893Z` | X6 | 2.1.0 |
| Llama 3.2 3B Instruct | Detailed | 6.3 | 9.9 s | 2.71 GiB | `eval-2026-11-27T23-03-46-893Z` | X6 | 2.1.0 |
| Nemotron 3.5 Bolt E4B | Succinct | 4.4 | 21.5 s | 5.79 GiB | `eval-2026-11-27T23-03-46-893Z` | X6 | 2.1.0 |
| Nemotron 3.5 Bolt E4B | Detailed | 3.2 | 21.4 s | 3.33 GiB | `eval-2026-11-27T23-03-46-893Z` | X6 | 2.1.0 |

- Compare rows of the same style on the same phone. A Detailed answer is longer and slower per
  token than a Succinct one, so 16.6 vs 10.0 tok/s for Qwen3-1.7B on 14 Nov is the style, not a swing.
- The same model and style still moves between runs (Qwen3-1.7B Detailed on the F3: 8.5 to 10.0
  tok/s): the phone's heat and the build differ. Each run is shown, not averaged.
- A greeting answers Succinct even in a Detailed pass; it is counted in the pass it ran in.

## History: measurements from the 1.x app

These numbers are from the 1.x Expo app, on the Lab device 12 GB (X6), 2026-09-24
([the raw files](https://github.com/rferrari/boar-app/tree/36d1c5fa5b53f51994651d21292a4d07bc65fe7e/docs/evidence),
at the last commit that has them). They are kept as history and are not numbers for the
native app.

| Model | Median tok/s | Notes |
|---|---|---|
| Qwen2.5-1.5B | 11.4 | 17 questions; the phone was thermally throttled |
| Phi-3.5-mini | 4.0 | most complete comparisons and syntheses |
| Qwen2.5-7B | 2.7 | accurate, often too slow for the 120 s step limit |
| LFM2.5-8B-A1B | 14.8 | thinks first; 4 of 17 answers lost to reasoning that used the whole budget |
