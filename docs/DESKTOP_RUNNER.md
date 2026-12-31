# Desktop runner: BOAR's answer path on a Linux computer

The desktop runner answers a question set on a Linux x86_64 computer through the same answer code the phone runs:
the same search over the knowledge base and packs, the same prompts, the same staged answer, the same rows the
phone's bench runner writes. A 60-question run takes minutes on a desktop CPU, under two minutes on a desktop GPU,
instead of most of an hour on a phone. Use it to try a change to search, prompts or sources before taking it to a
phone. It doesn't replace the phone: speed, memory and heat are only measured there (see "What differs from the phone").

- It is `DesktopRunner` in the engine's unit tests
  (`android-native/engine/src/test/java/team/sopa/boar/engine/eval/DesktopRunner.kt`). It is skipped unless
  `BOAR_DESKTOP_QUESTIONS` is set, so `./gradlew :engine:testDebugUnitTest` and CI run it as a skipped test.
- It is test code: none of it is in the APK. The native library it loads is built for the host by its own CMake file
  (`android-native/engine/desktop/`); the Android build doesn't read that folder.
- It reads the app's own files from the checkout: `personalities.json`, `catalog.json`, `eval-set.json`, the topics,
  BOAR's guide and FAQ, the bundled corpus and the Portuguese lexicon.

## Prerequisites

- Linux x86_64, JDK 17 (`JAVA_HOME`), CMake 3.22 or newer, a C++17 compiler (GCC or Clang).
- The git submodules (llama.cpp and zstd under `android-native/engine/src/main/cpp`):
  `git submodule update --init`.
- An answer model (GGUF) and the search model, granite-embedding-97m-multilingual-r2 (`granite-embedding-97m-multilingual-r2-Q8_0.gguf`, sha256 `bf3cc111…`). Both are
  listed with their download links and checksums in `android-native/app/src/main/assets/boar-data/catalog.json`
  (`sourceUrl`, `sha256`). By default the runner looks in `~/.local/share/boar-test-models/`
  (`qwen3-1.7b-q4km.gguf`, `embedding.gguf`).
- Optional: knowledge packs (`.sqlite`), for example the Wikipedia Vital Articles pack from the GitHub release
  `knowledge-packs` (`wiki-vital5-en-5500c-r2.sqlite`), or one you build (`docs/KNOWLEDGE_PACKS.md`). A pack embedded with
  another search model is skipped, as on the phone. Packs, models and results are never committed.
- For the GPU path: a llama-server binary built with CUDA, and an NVIDIA GPU (`nvidia-smi`).

## Build

```bash
cd android-native
engine/desktop/build.sh            # -> engine/build/desktop-native/libboar_engine.so, about a minute
```

The same `boar_jni.cpp` and `boar_sqlite.cpp` as the app, the pinned llama.cpp, SQLite and zstd, built for this CPU
(`GGML_NATIVE`, one CPU backend, OpenMP). `include/android/log.h` stands in for the NDK's: the engine's log lines go to
stderr (debug lines only with `BOAR_DESKTOP_VERBOSE=1`). `run.sh` runs it before every run; CMake rebuilds only what
changed, so the library always matches the checkout.

## Run on the CPU

```bash
cd android-native
export JAVA_HOME=/path/to/jdk-17
BOAR_DESKTOP_PACKS=/path/to/wiki-vital5.sqlite \
BOAR_DESKTOP_KB=$HOME/.cache/boar-desktop-runner/aoair_knowledge.db \
  engine/desktop/run.sh <request.json | topic.json> <out-dir> [limit]
./gradlew --stop
```

`run.sh` runs `./gradlew :engine:testDebugUnitTest --tests '*DesktopRunner*'` with the variables below. The first run
builds the knowledge base (about two minutes); later runs reuse the file named by `BOAR_DESKTOP_KB` and embed only
what's new.

## Run on the GPU

Generation moves to a llama-server on the GPU; search, embeddings and the knowledge base stay on BOAR's engine on the
CPU. The chat prompt is still BOAR's own: the same GGUF is opened through BOAR's engine (small context, mapped weights)
only to format it, so the server receives the bytes the phone would.

```bash
cd android-native
LLAMA_SERVER=/path/to/llama-server engine/desktop/serve.sh /path/to/model.gguf 18080   # prints "ready"
BOAR_DESKTOP_SERVER=http://127.0.0.1:18080 BOAR_DESKTOP_MODEL=/path/to/model.gguf BOAR_DESKTOP_PACKS=... BOAR_DESKTOP_KB=... \
  engine/desktop/run.sh <request.json> <out-dir> [limit]
kill "$(cat "${XDG_RUNTIME_DIR:-${TMPDIR:-/tmp}}/boar-serve-18080.pid")"
```

- `serve.sh` starts the server with one slot (`-np 1`), context 4096 and prompt caching, like BOAR's single session. A
  server that doesn't come up within 120 s is stopped. It offloads every layer when the model and about 1 GB fit in
  the free VRAM; otherwise llama-server's `--fit` picks the layers that fit. A third argument sets `-ngl` by hand. It
  refuses a port that is in use, so it never touches another server.
- **LD_LIBRARY_PATH**: a CUDA build of llama-server often ships its CUDA runtime libraries (cudart, cublas) in a folder
  beside it rather than system-wide. Without them it silently runs on the CPU. `serve.sh` puts the binary's folder and
  `LLAMA_CUDART` (that folder) on `LD_LIBRARY_PATH`, and stops if `libggml-cuda.so` can't find them.
- A model the pinned llama.cpp can't open (a newer architecture): set `BOAR_DESKTOP_SERVER_TEMPLATE=1` and the prompt
  is formatted by the server's `/apply-template` with the model's own template, thinking off. Every row says who
  formatted it (`promptFormatter`: `jni` or `server`).
- Sampling is sent as BOAR's chain (top-k, top-p, min-p, temperature; repeat penalty 1.0) and the server's timings
  become the row's prompt and decode numbers.

## Question sets

`BOAR_DESKTOP_QUESTIONS` (the first argument of `run.sh`) is one of:

- **A bench request**, the JSON the phone's `BenchActivity` reads (`docs/DEVICE_EVALUATION.md`), parsed by the same
  code (`DeviceEval.parseRequest`): its own `"questions"` (`[{"id", "query", "category"}]`, with `"pipeline": "legacy"`
  and an optional `"evalSetVersion"`), or `"queries"` (ids from the built-in `eval-set.json`), or neither (the built-in
  set). `"style"` and `"searchArm"` are used when the environment doesn't set them; models, labs and presets are the
  phone's and are ignored.
- **A bench topic**, `android-native/app/src/main/assets/boar-data/topics/<id>.v<n>.json`: its questions as the app
  takes them, and each row carries `topic`, `topicVersion` and `checks` (the topic's rules, `Scorecard.check`), as the
  phone's scorecard reads them.

## Environment

| Variable | Default | What it does |
|---|---|---|
| `BOAR_DESKTOP_QUESTIONS` | none: the runner is skipped | The request or topic file (`run.sh` sets it) |
| `BOAR_DESKTOP_OUT` | `engine/build/desktop-runner` | Where the rows and `runner.log` go (`run.sh`'s second argument) |
| `BOAR_DESKTOP_LIMIT` | every question | Only the first N questions (`run.sh`'s third argument) |
| `BOAR_DESKTOP_LIB_DIR` | | The folder with the host `libboar_engine.so` (`run.sh` sets it) |
| `BOAR_DESKTOP_MODEL` | `~/.local/share/boar-test-models/qwen3-1.7b-q4km.gguf` | The answer model |
| `BOAR_DESKTOP_MODEL_ID` | the file name without `.gguf` | The row's `modelId`; a catalog id also gives its label |
| `BOAR_DESKTOP_EMBEDDING` | `~/.local/share/boar-test-models/embedding.gguf` | The search model; it must be the catalog's search model (checked by sha256). A knowledge base built with another one mixes two models' vectors: start a new `BOAR_DESKTOP_KB` |
| `BOAR_DESKTOP_KB` | `<out>/aoair_knowledge.db` | The knowledge base file, built on the first run and reused |
| `BOAR_DESKTOP_PACKS` | none | Pack files, colon-separated, opened read-only, in name order |
| `BOAR_DESKTOP_IMPORTS` | none | The user's files (.txt, .md, .csv, .json, .pdf through `pdftotext`), colon-separated, imported into the knowledge base as Knowledge → My imports does. They stay in that file: use a copy of `BOAR_DESKTOP_KB` |
| `BOAR_DESKTOP_FILE_QUESTIONS` | on | `off`: a question about the imported files (`FileQuestion`) searches everything like any other, to compare with the search before BOAR-262 |
| `BOAR_DESKTOP_THREADS` | every core | Threads for the answer model (the search model uses at most 4) |
| `BOAR_DESKTOP_STYLE` | the request's, else the app's default (Detailed) | The answer style (`personalities.json` id) |
| `BOAR_DESKTOP_ARM` | the request's `searchArm`, else `A` | Which answer path and sources, below |
| `BOAR_DESKTOP_SERVER` | none: generation on the CPU | A llama-server URL for the GPU path |
| `BOAR_DESKTOP_SERVER_TIMEOUT_S` | 600 | The longest wait for the server's next bytes; then the question fails instead of hanging |
| `BOAR_DESKTOP_SERVER_TEMPLATE` | unset | Set: the server formats the prompt (a model the pin can't open) |
| `BOAR_DESKTOP_PROMPT_LOG` | none | A file that gets every prompt sent to the model, one JSON string per line |
| `BOAR_DESKTOP_COMMIT` | `git rev-parse --short=8 HEAD` | The commit in the rows' `appVersion` (`<versionName>-desktop-<commit>`) |
| `BOAR_DESKTOP_VERBOSE` | unset | Set: the engine's debug log lines on stderr |
| `BOAR_DESKTOP_PASSAGE_RERANK` | on | `off`: the search before V24 (the rerank by stored passage vectors, `PassageRerank`), to compare a run with the app's. V24 is on only when every pack stores `chunk_vecs` from the search model; the log says which |
| `LLAMA_SERVER`, `LLAMA_CUDART` | | `serve.sh`: the llama-server binary, and its CUDA runtime folder |

## Arms

`BOAR_DESKTOP_ARM` picks one; each row says which (`arm`) and which sources it read (`searchArm`).

| Arm | What it runs | In the app? |
|---|---|---|
| `A` (default) | The chat's path today: `StagedAnswer`, one generation, the style's prompt and Auto length, today's sources (`Compress.forAnswer`, SearchArm `D`) | Yes: Succinct, and Detailed on a phone under 12 GB or with a context under 4,096 tokens |
| `D` | The same prompt and sources as one answer through `AnswerPipeline` (staged off) | Yes, with Staged Answers off |
| `S1-1000` | `A`, then more of the top 3 articles up to about 1,000 source tokens (`MoreOfArticle`, the app's own code) | Yes: the Detailed style (the default) on a 12 GB phone with a context of at least 4,096 tokens. Pick it to match such a phone |
| `N` | `A`, with the sentences that carry the figure the question asks for (height, population, dates…) added inside the sources' own budget (`NumberArm`) | No, a measurement (engine test code) |
| `N-1000` | `N`, the figures filling up to 1,000 source tokens | No, a measurement |

Rows of `S1-1000`, `N` and `N-1000` carry `armNote`: what the arm did (S1: the articles, how many passages each had and
how many it added; N: the measure hints, the figures added and where they came from).

## Outputs

`<out>/<runId>.jsonl`, one row per answer, the same fields as the phone's `eval-out/<runId>.jsonl`
(`DeviceEvalRunner`'s `stagedRow` and `answerRow`), so `node scripts/eval-summary.mjs --report <rows>.jsonl` reads it.
Desktop rows also have:

- `host` (`desktop` or `desktop-server`), `promptFormatter`, `threads`, `arm`, `searchArm`, `armNote`;
- `dirty`: the checkout had uncommitted changes to tracked files (then `appVersion`'s commit isn't the whole story);
- `sourcesSent` (each source as the prompt has it: title and body) and `sourceTokens`;
- `unsupportedNumbers` on every path (the answer's numbers that no source and not the question has);
- `appVersion` `<versionName>-desktop-<commit>`.

`<out>/runner.log` has one line per question (outcome, time, first source).

To boar-bench's traces (EvalTrace v1), with boar-bench's public questions:

```bash
traces="$PWD/traces.jsonl"
node scripts/eval-to-traces.mjs <out>/<runId>.jsonl ../boar-bench/bench/v0.1/questions.public.jsonl \
  --host "desktop runner, <CPU or GPU>" > "$traces"
(cd ../boar-bench && node harness/validate.mjs "$traces")
```

The same script converts a phone's rows (`--host "<phone>"`, `--ram-gb` its RAM).

## Parity with the phone

The runner was checked against a POCO F3 (8 GB) running BOAR 2.1 on boar-bench v0.1's 60 questions, Qwen3 1.7B Q4_K_M,
the Vital Articles pack and the Encyclopedia knowledge base, Detailed, 1 Dec 2026 (the two-turn staged answer of that
day; the runner follows the one-generation answer since):

| | Desktop CPU | Desktop GPU | F3 |
|---|---|---|---|
| Answers | 60/60 | 60/60 | 60/60 |
| Answers with sources | 54/60 | 54/60 | 54/60 |
| Same first retrieved title as the F3 | 59/60 | 59/60 | |
| Median answer words | 126 | 121 | 128.5 |
| Whole run | 26 min | 105 s | 43 min |

The one different first title (vit-trv-004) was "Paris" here and "13th arrondissement of Paris" on the F3. On the GPU
path the formatted prompt of a checked question (vit-hum-001) was byte for byte the CPU path's (same sha256), and the
server tokenized it to the same length.

## What differs from the phone

- The CPU kernels (x86 AVX2 instead of ARM NEON and i8mm) and the thread count (every core instead of the phone's big
  cores). The same answers in kind, other speeds: don't quote desktop timings as phone timings.
- The engine settings are the Auto ones of an 8 GB phone (context 4096, batch 512, F16 KV, repacked weights) whatever
  this computer has. On the GPU path the server's own build (a newer llama.cpp) generates.
- Temperature 0.3 with a random seed, as on the phone: the wording differs on every run, there too.
- The knowledge base is built here from the checkout, not copied from a phone: it matches a phone set up with the
  Encyclopedia tier.
- No Boar Labs: no plugin tools or checks, and no plugins note in the prompt of a question about BOAR itself (a build
  without experimental features). No time limits on a stage, as the phone's bench runner.
- Memory (`peakRssBytes`) is the JVM's, not an app's.

## The search alone: RetrievalProbe

`RetrievalProbe` (engine tests, skipped unless `BOAR_PROBE_SETS` is set) runs only the chat's source step (classify,
`Retriever.retrieve(question, 4)`, `Compress.forAnswer`) and writes one row per question with the sources sent, their
tokens and the search time: no answer model. Arms (`BOAR_PROBE_ARMS`): `base` (the search before V24), `app` (the app's
search as it ships) and `V24ref` (the Dec 4 measurement's V24, outside the app, embedding passages that have no stored
vector; a pack with `chunk_vecs` from the search model gives its stored ones). `BOAR_PROBE_SETS` is `label=file;label=file`
(a bench topic, or a device request: its questions, queries or preset); the other variables are the runner's, with its defaults (`BOAR_DESKTOP_PACKS`,
`BOAR_DESKTOP_EMBEDDING`, `BOAR_DESKTOP_KB` with `BOAR_DESKTOP_NO_KB=1` for an empty one, `BOAR_DESKTOP_OUT`,
`BOAR_DESKTOP_LIB_DIR`), plus `BOAR_PROBE_REPEAT` (searches per question, median time; each search forgets the
packs' remembered scans and stems first, as a new question would find them).
