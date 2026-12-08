# Benchmark models on a real phone

BOAR can benchmark any installed model on a real Android phone, started from your
computer over adb. The phone runs the questions and shows live progress on its
Evaluation screen; the computer pulls the results.

## Two ways to run it

**From the computer.** The evaluation runner is `BenchActivity`. It is exported with
`android.permission.DUMP`, which adb's shell holds and other apps don't, so only adb
(USB or wireless debugging) can start it. It works on release builds.

**On the phone.** Model Catalog › Models Evaluation (or the side menu in builds with
`SHOW_EVAL_IN_MENU`) › New evaluation: pick the models, how deep and which topics, the phone
setup (Auto, or Custom for this run only), then Start. When it's done, save the run as JSONL or
CSV on the phone. Every run stays under Saved runs, with its score.

Both run the same evaluation code (`android-native/app/src/main/java/team/sopa/boar/eval/`
and `android-native/engine/src/main/java/team/sopa/boar/engine/eval/`), so results are
identical in shape and comparable.

## Setup, once

1. **On the computer:** `adb` (Android SDK platform-tools) on your `PATH`, and Node for
   the report (`scripts/eval-summary.mjs` needs no `npm install`).
2. **On the phone:** Developer options › USB debugging on. Connect the cable and accept
   "Allow USB debugging". `adb devices` must show it as `device`.
3. **BOAR installed** ([AGENTS.md](../AGENTS.md)), first-run setup finished, and every
   model you want to compare downloaded. The runner never downloads models.

## Commands

```bash
adb devices                                        # exactly one device, state "device"
req=$(printf '%s' '{"requestId":"req-1","models":["qwen2.5"],"queries":["greeting-1"]}' | base64 -w0)
adb shell am start -n team.sopa.boar/team.sopa.boar.bench.BenchActivity \
  --es run eval --es request64 "$req"
adb logcat | grep -i eval                          # progress
adb pull /sdcard/Android/data/team.sopa.boar/files/eval-out eval-results/
node scripts/eval-summary.mjs --report eval-results/eval-out/<runId>.jsonl
node scripts/eval-summary.mjs --answers eval-results/eval-out/<runId>.jsonl   # answers side by side, for grading
```

- `models` matches part of an installed model's id or label (adaptive routing isn't
  supported by the native runner yet). Leave out `queries` for the full question set
  ([EVAL_QUERIES.md](EVAL_QUERIES.md)); `queries` takes ids or categories.
- `"labs": [ids]` names the Boar Labs plugins that answer and check in this run, as in
  the chat with only those labs on, e.g. `"labs":["calc","facts"]`. Without it, the labs
  switched on in the app answer. Run the same questions with and without a lab to compare.
- Answer, staged and Deep Research rows have `searchArm`, the sources they read: `D` (today's) or `S1-1000` (Read more
  sources: more of the top 3 articles up to about 1,000 tokens). A run follows the app, `S1-1000`
  only on a 12 GB phone (10 GiB as Android reports it), in the chat's answers when Settings →
  Chats → Read more sources is on, and in Deep Research rows always. `"searchArm": "D"` or
  `"S1-1000"` in the request overrides that for those rows, on any phone, to compare the two.
  Personal Files rows (the parts go whole) and instant tool answers (no search) have no `searchArm`,
  override or not. S1 also needs a context of at least 4,096 tokens; under it the row reads D.
- Every run answers at the default Creativity (Balanced, temperature 0.3), whatever Settings → Chats → Creativity says.
- `--ei waitmin 10` is how long the runner waits for the request.
- For a debug build use `team.sopa.boar.debug`, for a Labs build `team.sopa.boar.labs`,
  in both the component and the pull path.

## Test switches

`BenchActivity` takes one `--es run <switch>`. Every switch is adb-only for the same reason (`DUMP`); none of them is
reachable from the app's screens. Logs go to logcat under the tag shown.

| Switch | What it does | Options | Log tag |
|---|---|---|---|
| `eval` | The evaluation runner above | `--es request64 <base64 JSON>`, `--ei waitmin <minutes>` (default 10) | `BOAR_EVAL` |
| `retrieval` | Runs the app's own search on a list of questions and writes `files/retrieval/results.json` (passages, scores, similarity) | `--es q64 <base64 JSON array of questions>`, `--ez copyPacks true` | `BOAR_PARITY` |
| `bench` | llama-bench style speed test of one model file | `--es model <file.gguf>`, `--ei threads`, `--es cpus big`, `--ei nctx`, `--ei batch`, `--es kv F16\|Q8_0\|Q4_0`, `--es fa AUTO\|ON\|OFF`, `--ei pp/tg/reps` | `BOAR_BENCH` |
| `ask` | One question to one model with the same settings | as `bench`, plus `--es prompt "…"`, `--ei npredict` | `BOAR_BENCH` |
| `labtest` | A Boar Labs self-test without its screen: `image` (Designer: every size, a cancel check), `printer` (Press: made-up baskets to PDF and Markdown) | `--es lab image\|printer`, `--es args "all=1;seed=7"` | `BOAR_LABTEST` |

Example: `adb shell am start -n team.sopa.boar/team.sopa.boar.bench.BenchActivity --es run labtest --es lab printer`.

## Results

Copied to `files/eval-out` (under `/sdcard/Android/data/<package>/`) when the run ends:

- `<runId>.jsonl`: one row per answer, the source of truth
- `<runId>.manifest.json`: what the run ran on (build, phone, models, packs, search model, styles, creativity,
  question sets); `eval-index.mjs` compares only runs whose manifests match
- `<runId>.run.json`: the run's progress while it runs
- `requests/<requestId>.status.json`: the final status reported by the phone

`eval-results/` is gitignored; commit a run on purpose when you want it on record. The
questions, every result field and the rules for comparing runs are in [EVAL_QUERIES.md](EVAL_QUERIES.md). Each row
says whether its timing counts (`timingValid`: false with the screen off or the phone hot): keep the screen on.

## Tips

- **Check the phone isn't busy.** Starting the runner brings BOAR to the front. Don't start
  a run during a model download.
- **Keep the screen on and the app open.** Locking the phone moves BOAR to the background.
  Some phones, such as Xiaomi/HyperOS, block changing "Stay awake" over adb. If the screen
  would time out during a long run, send a keypress now and then:
  `while true; do adb shell input keyevent KEYCODE_WAKEUP; sleep 30; done`.
- **Heat matters.** Tokens/sec drops as the phone warms up during a long run. Compare
  models from runs in similar conditions, and note the battery temperature
  (`adb shell dumpsys battery`).
- **A model that fails to load isn't skipped silently.** Every question is recorded as a
  failure with the reason, and the run moves on to the next model.
- **Answers vary slightly between runs** (temperature 0.7). Timings compare well; for
  quality, look at more than one run.

## Debug builds only

A debug or devtest build (`./gradlew assembleDebug`, id `team.sopa.boar.debug`) has a few more bench tools for
measuring search and search models. They come only through the `eval` request above (adb, no screen). A release build
refuses each of them: the request fails at once with `"<field>" are for debug builds only`, nothing runs, and a
release build never reads `files/embedding-test/` (every entry point checks `BuildConfig.DEBUG`;
`DebugBenchGateTest` checks that each one does).

Push files into a debug build's own folder with `run-as` (debug builds only):

```bash
PKG=team.sopa.boar.debug
adb push granite.gguf /data/local/tmp/
adb shell "run-as $PKG sh -c 'mkdir -p files/embedding-test && cp /data/local/tmp/granite.gguf files/embedding-test/embedding.gguf'"
adb push android-native/engine/src/test/resources/embedding-test/questions.v1.json /data/local/tmp/
adb shell run-as $PKG cp /data/local/tmp/questions.v1.json files/embedding-test/questions.v1.json
adb push build/knowledge-pack/et-l4-granite.sqlite /data/local/tmp/
adb shell run-as $PKG cp /data/local/tmp/et-l4-granite.sqlite files/corpus/et-l4-granite.sqlite
adb shell rm /data/local/tmp/granite.gguf /data/local/tmp/questions.v1.json /data/local/tmp/et-l4-granite.sqlite
```

### The search model switch

A GGUF at `files/embedding-test/embedding.gguf` replaces the search model from the next app start, in the chat and in
the bench, and only packs built with that file open (their `meta` `embeddingModelSha256` is the file's SHA-256; `pack:build`
builds with the app's model only, so such a pack is built outside it). The built-in
knowledge base keeps its own vectors, so its meaning hits mean nothing while the switch is on: it is for timing and
memory, not answer quality. Delete the file and force-stop the app to go back
(`adb shell run-as $PKG rm files/embedding-test/embedding.gguf`).

### Search timings and memory on every row

In a debug build every row also has its search measured (empty or absent in a release build):

| Field | Meaning |
|---|---|
| `embedderFile`, `embedderSha256`, `embedderLoadMs` | The search model the run loaded (the switch's, else `models/embedding.gguf`) and its load time |
| `searchMode` | `retriever` (the app's search) or `meaning-all` |
| `searchPacks`, `searchKnowledgeBase` | The packs that opened, and whether the built-in knowledge base was searched |
| `scannedChunks` | `meaning-all` only: the chunks each question is compared with |
| `questionEmbedMs`, `embedCalls`, `embedMs` | The first embedding (the question's), how many embeddings the row made and their total time |
| `searchCalls`, `firstSearchMs`, `searchMs` | How many searches the row ran (Deep Research runs several), the first one's time and the total |
| `searchExEmbedMs` | `searchMs` without the embeddings made inside the searches: the search's own work |
| `memAvailableBeforeSearchBytes`, `memAvailableBeforeSearchMinBytes` | `MemAvailable` (`/proc/meminfo`) before the first search, and the lowest before any |

`"searchOnly": true` (any build) runs only each question's search with the model loaded, no answer (path
`search-only`); in a debug build its rows carry these fields too, so the search is timed with the answer model in
memory.

### Request fields

| Field | Meaning |
|---|---|
| `"retrieval": "meaning-all"` | Meaning only, by brute force: the question's vector against every chunk of the loaded format-1 packs, the 4 best, no keyword candidates and no similarity floor. Rows say `retrievalMode` `meaning`, `searchMode` `meaning-all` |
| `"packs": ["et-l4-granite"]` | Only these packs (file names in `files/corpus` without `.sqlite`) load. The run fails if one is missing or wasn't built with the loaded search model |
| `"knowledgeBase": false` | An empty knowledge base, so the packs are the only library |
| a question's `"expectedKbTitles": ["Photosynthesis"]` | In a request's own `questions`: the article that answers it, so its rows say `expectedKbHit` (recall at 4) |

Example, the switch's model over its own pack, search only:

```bash
req=$(printf '%s' '{"requestId":"et-1","models":["qwen3-1.7b"],"searchOnly":true,"packs":["et-l4-granite"],"knowledgeBase":false,
  "pipeline":"legacy","evalSetVersion":"embedding-test-v1",
  "questions":[{"id":"q01-en","query":"How do plants turn sunlight into chemical energy?","expectedKbTitles":["Photosynthesis"]}]}' | base64 -w0)
adb shell am start -n $PKG/team.sopa.boar.bench.BenchActivity --es run eval --es request64 "$req"
```

### embedBench: one search model on the phone

`{"requestId":"eb-bge-1","embedBench":{…}}` loads one search model (nothing else: it runs alone, with no other request
field), the way the app does (context 512), and measures it. No answer model loads. Its object takes:

| Field | Default | Meaning |
|---|---|---|
| `model` | `models/embedding.gguf` | A `.gguf` under `files/` (`embedding-test/embedding.gguf` for the switch's) |
| `threads` | 2 | 1 to 8 |
| `limit` | all | How many library passages to embed (the built-in corpus, then `corpus/corpus-standard.json` and `corpus/corpus-full.json` when present), as setup embeds them: `title\nbody` |
| `pack` | none | A pack in `files/corpus` built with this model: each question is searched in it alone (an empty knowledge base) with the app's search and with the brute force, for recall at 4 |
| `questions` | `embedding-test/questions.v1.json` | The test questions under `files/` (40, each in English and Portuguese; the file is `engine/src/test/resources/embedding-test/questions.v1.json`). Missing: no query timings or search |

```bash
req=$(printf '%s' '{"requestId":"eb-bge-1","embedBench":{"limit":300}}' | base64 -w0)
adb shell am start -n $PKG/team.sopa.boar.bench.BenchActivity --es run eval --es request64 "$req"
adb shell run-as $PKG cat files/eval/requests/eb-bge-1.status.json      # state, phase (load, passages, search)
adb pull /sdcard/Android/data/$PKG/files/eval-out/embedbench-eb-bge-1.json
```

It writes `files/eval/embedbench-<requestId>.json` (copied to `eval-out`), one object:

| Field | Meaning |
|---|---|
| `requestId`, `model`, `modelBytes`, `sha256`, `threads`, `nCtx`, `device` | What ran, where |
| `thermalStart`, `thermalAfterPassages`, `thermalEnd` | Android's thermal status (0 none … 6 shutdown) |
| `batteryStart`, `batteryEnd` | `[level %, temperature °C]` |
| `rssBeforeLoad`, `rssAfterLoad`, `rssAfterQueries` | The app's resident memory (VmRSS), bytes |
| `memAvailableBeforeLoad`, `memAvailableAfterLoad`, `memAvailableAfterPassages`, `memAvailableAfterSearch` | `MemAvailable`, bytes |
| `loadMs` | The model's load time |
| `dims` | The vector size |
| `queryEmbedMs` | Each question's embedding time, in the questions' order (English, then Portuguese, per question) |
| `passages`, `passagesWallMs`, `passageMs`, `passageChars` | How many passages, the total wall time, each one's time and length |
| `peakRssPassages` | The peak VmRSS while embedding passages |
| `searchPack`, `scannedChunks` | With `pack`: the pack and its chunk count |
| `search` | With `pack`: per question and language, `app` (the app's 4 titles), `appHit`, `appMs`, `appEmbedMs`, `meaning` (the brute force's 4), `meaningHit`, `meaningMs` |
| `summary` | `queryEmbedMedianMs`, `passageEmbedMedianMs`, and with `pack` `recallAt4` per language: `app` and `meaning` hits `of` the questions, with their median times |
