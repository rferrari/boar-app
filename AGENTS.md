# AGENTS.md: building BOAR from source, and where things are

For an AI coding agent, or anyone scripting a build. It covers exact commands and the
constraints that make the naive path fail. What the app is: `README.md`.

## Where things are

Paths under `android-native/` unless they start with `docs/`, `scripts/` or `.agents/`.

| Area | Code | Read first |
|---|---|---|
| A question, from send to answer | `app/.../chat/ChatViewModel.kt` (`send`), `engine/.../routing/AnswerPath.kt`, `engine/.../answer/` | `docs/PLUGINS.md`, "How a question flows"; `docs/ADAPTIVE_ROUTING.md` |
| Library search (retrieval) | `engine/.../rag/` (`Retriever.kt`, `RetrievalParams.kt`) | `docs/KNOWLEDGE_PACKS.md`, "How the app searches a pack" |
| Plugins (code name labs) | `app/src/labs/`, one folder per plugin in `app/src/labs/plugins/` | `docs/PLUGINS.md` |
| The model engine (llama.cpp, SQLite, zstd over JNI) | `engine/src/main/cpp/`, `engine/.../Engine.kt` | `docs/MODELS.md` |
| Models and packs offered | `app/src/main/assets/boar-data/catalog.json` | `docs/MODELS.md` |
| Setup, PIN, settings | `app/.../ui/setup/`, `app/.../security/PinLock.kt`, `engine/.../settings/` | `docs/USING.md` |
| Screens and settings rows (follow these for any UI) | `app/.../ui/settings/SettingRows.kt` | `docs/UI_PATTERNS.md` |
| Evaluation on a phone | `app/.../bench/BenchActivity.kt`, `app/.../eval/DeviceEvalRunner.kt`, `engine/.../eval/` | `docs/DEVICE_EVALUATION.md`, `docs/EVAL_QUERIES.md` |
| Tests | `engine/src/test/` (JVM, about 1,300; no phone needed) | `.agents/skills/boar-tests/SKILL.md` |
| Scripts (packs, reports, release checks, plugin engines) | `scripts/` (own `package.json`) | the script's header |
| Releasing | `app/build.gradle.kts` (version), `scripts/check-release-apk.sh` | `docs/RELEASING.md` |

`engine/...` is `engine/src/main/java/team/sopa/boar/engine/`; `app/...` is `app/src/main/java/team/sopa/boar/`.

## Skills

Task guides for coding agents, in `.agents/skills/<name>/SKILL.md`. Each one says when to use it:

- `boar-plugin`: make a new plugin, from its folder to a release build.
- `boar-tests`: write and run the Kotlin tests so they compile and fail first.
- `boar-bench`: evaluate a model on a connected phone, with the built-in questions or your own.
- `boar-pack`: build a knowledge pack, put it on a phone, share it.
- `boar-offline-bundle`: build the offline APK that carries its models.
- `boar-validate`: check a finding or a fix claim before trusting it.
- `boar-release-gate`: check the commits since the last tag before tagging a release.

Claude Code reads skills from `.claude/skills`. Link each one, which keeps any skills you already have there:
`mkdir -p .claude/skills && for d in .agents/skills/boar-*; do ln -sfn "../../$d" ".claude/skills/$(basename "$d")"; done`.
`CLAUDE.md` loads this file.

## The app is native Kotlin in `android-native/`

BOAR 2.x is a native Android app:

- `android-native/app`: the app (Kotlin, Jetpack Compose). Package `team.sopa.boar`,
  application id `team.sopa.boar` since 2.2. Up to 2.1 it was `team.sopa.aoair` (kept from 1.x); the 2.2 release
  changed it, so it does not install over older builds: users uninstall the old BOAR (losing its models and chats)
  and install the new one. The signing key is the same.
- `android-native/engine`: llama.cpp, SQLite and zstd through JNI (`libboar_engine.so`),
  plus the retrieval, routing, model and evaluation code. Most unit tests live here.
- `android-native/app/src/labs/plugins/<folder>/`: Boar Labs plugins, one folder each, usually named by the
  lab id (Designer: `plugins/designer`, id `image`)
  (`docs/PLUGINS.md`).

The rest of the repo root:

- `assets/`: the Portuguese lexicon and the bundled corpus, copied into the app at build
  time (and read by the engine tests).
- `.env`: build flags (below). Not committed.
- `scripts/`: Node and shell build tools (knowledge packs, evaluation reports, release
  checks, the labs' engines). They have their own `scripts/package.json`; run them from the
  repo root (`node scripts/<name>.mjs`) after `npm --prefix scripts install`. The app build
  doesn't need them.
- `docs/`: the guides. The results server (Supabase) is its own repository,
  `sopa-agency/boar-evaluation` (private).

The old Expo / React Native app (1.x) is not in this branch. Its last code is on the `expo`
branch and the tag `expo-final`.

## Branches and releases

- **`main`** is where development happens and what's released (since 2.0.0). Branch from it
  (`feat/…`, `fix/…`, `docs/…`) and open your pull request against it. A release is a tag on
  `main`, after the checks in [docs/RELEASING.md](docs/RELEASING.md).
- `feat/offline-bundle` is the offline APK's packaging, still at 2.0.0-rc2; rebase it on `main`
  before building an offline APK. `expo` holds BOAR 1.x, parked (tag `expo-final`). Retired, kept
  as tags: `fullnative` (`archive/fullnative`) and `ios`, the 1.x Expo app's iPhone UI (`archive/ios`).
- The iPhone and Mac app is its own repository:
  [sopa-agency/boar-ios-app](https://github.com/sopa-agency/boar-ios-app).

## `make start`

`make start` at the repo root opens a numbered menu of the commands below (Set up a phone offline over USB, first: models and packs
sent from this computer, `scripts/usb-setup.mjs`, [docs/USB_SETUP.md](docs/USB_SETUP.md); Build, Check and Knowledge packs submenus, install on a phone or the emulator,
logcat, pull eval-out, bench presets, the dashboard, the checks) and comes back to it after each one. Every entry is
also a plain target for scripts and agents: `make help` lists them (`make build-debug`, `make install SERIAL=5485cf25`,
`make bench-preset PRESET=fast PKG=team.sopa.boar.debug`, `make test`). The actions live in `scripts/start.sh`.
Nothing there uninstalls, wipes app data or pushes; an install that hits `INSTALL_FAILED_UPDATE_INCOMPATIBLE` stops and
explains instead of uninstalling. Phone names come from `scripts/phones.local.json` (`{"<serial>": "X6"}`, gitignored).

## Prerequisites

- JDK 17.
- Android SDK with platform 36, NDK `27.1.12297006` and CMake `3.22.1` (versions from
  `android-native/app/build.gradle.kts` and `engine/build.gradle.kts`). `ANDROID_HOME`
  set, or `sdk.dir` in `android-native/local.properties`.
- The git submodules: llama.cpp and zstd under `android-native/engine/src/main/cpp`.
  Without them the CMake step fails. Engine unit tests and `compileDebugKotlin` run without them; building an APK
  needs them.
- For installing: a 64-bit ARM phone (only `arm64-v8a` is built) with USB debugging on
  and `adb devices` showing it as `device`.

## Build a release APK

```bash
git clone --recursive https://github.com/rferrari/boar-app.git
cd boar-app
git submodule update --init          # only if you cloned without --recursive
cd android-native
./gradlew assembleRelease -Pboar.experimentalFeatures=true
# -> app/build/outputs/apk/release/boar-2.3.0-<commits>-g<commit>.apk (boar-2.3.0.apk at the tag)
adb install -r app/build/outputs/apk/release/boar-*.apk
./gradlew --stop                     # don't leave the Gradle daemon running
```

Without `-Pboar.versionName` git names the build from the last release tag: `2.3.0` exactly at `v2.3.0`,
`2.3.0-14-ga85125c` 14 commits after it (`2.3.0-dev` without git or tags), so a build from source never claims to be a
release. The release APK is named after the version (`boar-<versionName>.apk`). The 2.0.0 releases are built with `-Pboar.experimentalFeatures=true` (Boar Labs
included); 2.0.0-rc1 has `versionCode` 4, 2.0.0-rc2 has 5, 2.0.0 has 8, 2.1.0 has 9, 2.2.0 has 10, 2.3.0 has 11, 2.3.1 has 12, 2.3.2 has 13. About
shows the version, the git commit and the build date.

Other build types:

- `./gradlew assembleDebug`: id `team.sopa.boar.debug`, named "BOAR Debug" on the phone. It installs beside a
  release BOAR, never over it.
- `devtest`: id `team.sopa.boar.devtest` ("BOAR Devtest"), a throwaway install for instrumented tests that
  wipe data (`./gradlew :app:assembleDevtestAndroidTest`).

## Signing

The release build is signed with the key named in `~/.gradle/gradle.properties`, never in
the repo:

```properties
BOAR_UPLOAD_STORE_FILE=/path/to/boar-release.jks
BOAR_UPLOAD_KEY_ALIAS=...
BOAR_UPLOAD_STORE_PASSWORD=...
BOAR_UPLOAD_KEY_PASSWORD=...
```

Without them the release is debug-signed. That is fine for your own phone, but Android
won't install it over a BOAR signed with another key. You have to uninstall first, and
uninstalling deletes the downloaded models. Published releases are built locally, and
before upload `apksigner verify --print-certs` must show the release signer `7cf514f9…`
(`docs/RELEASING.md`).

## Build flags

Each flag can be set in `.env` at the repo root (not committed, one `NAME=value` per line), in the
environment, or as a Gradle property with `-P`.

| `.env` / environment | Gradle property | Default | Effect |
|---|---|---|---|
| `EXPERIMENTAL_FEATURES` | `boar.experimentalFeatures` | false | Boar Labs (the plugins) exists, in Settings → Plugins. It starts on, with the labs in `LabDefaults.ON` on |
| `EVAL_SHARING` | `boar.evalSharing` | false | Builds in the results server (`EXPO_PUBLIC_SUPABASE_URL`, `EXPO_PUBLIC_SUPABASE_PUBLISHABLE_KEY` from `.env`). Off: no Share button, runs stay on the phone as files. Both values are built into the app: only the publishable key, never a secret key |
| `SHOW_EVAL_IN_MENU` | `boar.showEvalInMenu` | false | Evaluation in the side menu (always reachable from Model Catalog → Models Evaluation) |
| `ALLOW_DEBUG_LOG` | `boar.allowDebugLog` | false | Models Evaluation › Device setup › Diagnostics › Debug log exists |
| `ALLOW_DRAWER_STATS` | `boar.allowDrawerStats` | true | The menu's memory and storage bars can be turned on |
| `ALLOW_UNCENSORED_MODELS` | `boar.allowUncensoredModels` | false | Uncensored models show in Discover GGUF models |
| | `boar.appIdSuffix` | none | `.labs` gives `team.sopa.boar.labs`, labelled "BOAR Labs", installed beside BOAR with its own data |
| | `boar.labs.executables` | true | In experimental builds, false leaves the labs' engines out of the APK |
| | `boar.labs.hide` | empty | Lab ids to leave out of the grid, comma-separated |
| | `boar.labs.released` | by task | `true` builds only the labs in `app/src/labs/released.txt` (each with its tests), code included; every build does this unless all its tasks are Debug or Devtest. `false` keeps every lab (a Labs build for advanced users) |
| | `boar.labs.declassify` | empty | Classified labs that have code (`object=` and `classified=`) built as themselves, comma-separated; e.g. `dailyQuiz` |

A Labs build that installs beside the normal BOAR:

```bash
./gradlew assembleRelease -Pboar.experimentalFeatures=true -Pboar.appIdSuffix=.labs -Pboar.labs.released=false
```

## Boar Labs engines

Big Boar (`libbmoe_cli.so`), Boar Wisp (`libcolibri_olmoe.so`) and Boar Designer
(`libsdcli.so`, `libsdcli_i8mm.so`) run their own executables. They are prebuilt into
`android-native/app/src/labs/plugins/<folder>/jniLibs/arm64-v8a/` (Designer: `plugins/designer`), which is gitignored, so a
fresh clone doesn't have them. They are packed into the APK only in experimental builds, and never for a lab under
review (`review=true` in its `plugin.properties`: Boar Wisp). Google Play Protect blocks an APK with engines it
doesn't trust ("Harmful app blocked"), so each engine that ships has to earn its place.

To build them, clone the upstream repos yourself at the commits pinned in
`scripts/engine-pins.env`, then:

```bash
scripts/build-lab-engines.sh ../colibri ../BigMoeOnEdge   # bmoe and colibri; needs ANDROID_HOME with NDK and CMake
scripts/build-sd-cli.sh ../stable-diffusion.cpp           # Designer's sd-cli
```

The scripts stop when a checkout isn't at its pinned commit (`ALLOW_UNPINNED=1` to build
anyway). Big Boar is tested with BOAR's patch series on BigMoeOnEdge; the script warns
when it's missing.

Without these files the experimental build still succeeds. The labs that need them still
show in the grid, and their page says the engine is missing. The exception is a release signed with the release key:
it stops when a released lab's engine (`engines=` in its `plugin.properties`) is missing, so a published APK always has
Designer's (`-Pboar.labs.allowMissingEngines=true` builds one without it on purpose).

## Tests

```bash
cd android-native
./gradlew :engine:testDebugUnitTest   # JVM unit tests, about 1,300; no device needed
./gradlew :app:compileDebugKotlin     # the app compiles
./gradlew --stop
```

CI runs the same two on pull requests (`.github/workflows/ci.yml`). They don't prove the
APK installs or runs. Don't claim a build or install works without a real device.

To answer a question set with the app's answer path on a Linux computer, without a phone (a skipped test unless
`BOAR_DESKTOP_QUESTIONS` is set): [docs/DESKTOP_RUNNER.md](docs/DESKTOP_RUNNER.md).

## After install: first-launch setup

First launch shows a one-time setup that downloads:

- the answer model: in Portuguese, LFM3-1.7B-BR (about 1.1 GB) on every phone. Otherwise Qwen3 4B
  (about 2.5 GB) when Android reports 10 GiB of RAM or more (12 GB phones), Qwen3 1.7B (about 1.1 GB)
  below that (`SetupModel.recommended` in the engine, by RAM and the setup language). The user can
  pick another one. On 12 GB phones LFM2.5 8B is also badged, as the fast pick.
- Granite Embedding R2 (granite-embedding-97m-multilingual-r2, 115 MB), the search (embedding) model.
- a knowledge package: Essential when it fits in the free space (the Wikipedia Vital Articles pack, about 405 MB; for a
  Portuguese setup the Portuguese core, about 344 MB). Without room for it, setup says how much to free, or goes on
  without a library. Encyclopedia (about a million articles: 7.2 GB in English, 4.3 GB in Portuguese) is offered, never
  picked for the user (Knowledge also offers the English Wikipedia as 500k, 3.8 GB, and 2M, 13.1 GB). Plus any topic packs picked on the same page. Packs come from the Hugging Face dataset
  `BOAR-App/boar-knowledge-packs`, with the GitHub release `knowledge-packs` as a fallback for packs up to 2 GB.

While it downloads, setup walks through its own pages (look, answer styles, your files, the
PIN, notifications, privacy, plugins). The app is gated behind this download. After it, BOAR
works without a network connection. Models are stored in the app's `files/` folder.

## Before pushing: CodeRabbit review

Run a local CodeRabbit review before every `git push`, in addition to the tests:

```bash
cr doctor                          # once: CLI installed and signed in
cr review --agent --base main     # this branch against main, structured findings
cr review --agent --uncommitted    # or only what isn't committed yet
```

`cr review --base main` gives the same review with readable output. A review can take several
minutes, so run it in the background. Check each finding against the current code before
acting on it: fix the ones that hold up, and note in one line why you skipped the others.
Re-run once after fixing, not in a loop.

If `cr doctor` says you are signed out, ask the person you're working with to run
`cr auth login` (a browser sign-in) before you push. If they choose to push without the
review, say so in the PR.

## Benchmarking models on a connected phone

The evaluation runner is `BenchActivity`. It is exported with
`android.permission.DUMP`, which adb's shell holds and other apps don't, so only adb (USB
or wireless debugging) can start it. It works on release builds.

```bash
adb devices                                        # exactly one device, state "device"
req=$(printf '%s' '{"requestId":"req-1","models":["qwen2.5"],"queries":["greeting-1"]}' | base64 -w0)
adb shell am start -n team.sopa.boar/team.sopa.boar.bench.BenchActivity \
  --es run eval --es request64 "$req"
adb logcat | grep -i eval                          # progress
mkdir -p eval-results && adb pull /sdcard/Android/data/team.sopa.boar/files/eval-out eval-results/
node scripts/eval-summary.mjs --report eval-results/eval-out/<runId>.jsonl
```

- `models` matches part of an installed model's id or label. Leave out `queries` for
  the full question set (`docs/EVAL_QUERIES.md`). `--ei waitmin 10` is how long the runner
  waits for the request.
- For a debug build use `team.sopa.boar.debug`, for a Labs build `team.sopa.boar.labs`,
  in both the component and the pull path.
- Results: `<runId>.jsonl` (one row per answer, the source of truth), `<runId>.run.json`
  and `requests/<requestId>.status.json`, copied to `files/eval-out` when the run ends.
- `scripts/eval-summary.mjs` needs only Node, no `npm install`.

Before and during a run:

- **Check the phone isn't busy.** Starting the runner brings BOAR to the front. Don't run
  it, reinstall, force-stop or uninstall while a model download is in progress. A stopped
  download has to be restarted from the app, and an uninstall deletes everything already
  downloaded. The phone's owner may be using it: ask first.
- **Keep the screen on.** Locking the phone backgrounds the app. If the phone won't accept
  `settings put global stay_on_while_plugged_in`, send
  `adb shell input keyevent KEYCODE_WAKEUP` every 30 seconds for the length of the run,
  then stop.
- **Use `"queries":["greeting-1"]` for a quick probe** of a new model (does it load, what
  prompt format does it get) before a full run.
- **Report only what the phone measured.** The JSONL is the source of truth. A model that
  fails to load is recorded as failures, not skipped.

To check a Hugging Face GGUF before anyone downloads it, read its header (the first few MB)
for `general.architecture` and `tokenizer.chat_template`. The architecture must be
supported by the llama.cpp submodule at its pinned commit.

Presets: `scripts/bench-preset.sh fast-plugins` starts a level (`fast`: Succinct on the 1.7B; `medium`: Succinct on the
1.7B and the 4B; `complete`: Succinct and Detailed on both, plus Deep Research for the research topic) with a topic
(`android-native/app/src/main/assets/boar-data/topics/<id>.v<n>.json`; the level alone runs the fixed 17), follows
the status, pulls the run and prints its scorecard. The request is `{"requestId":…,"preset":"fast-plugins"}`. Every run
is also listed on the app's Evaluations page.

Debug builds only (refused by a release build): `"embedBench"` (one search model's load, memory, embedding times
and a pack's recall), `"retrieval": "meaning-all"`, `"packs"`, `"knowledgeBase": false`, search timings and memory on
every row, and a search model pushed to `files/embedding-test/embedding.gguf` (docs/DEVICE_EVALUATION.md, "Debug
builds only").

A request can also name the Boar Labs plugins that answer and check, with `"labs": [ids]`
(for example `"labs":["calc","facts"]`), as in the chat with only those labs on. Without it,
the labs switched on in the app answer.

## Building a knowledge pack

Full guide: [docs/KNOWLEDGE_PACKS.md](docs/KNOWLEDGE_PACKS.md). The pack builder is Node
tooling in `scripts/`, separate from the app build. Run it from the repo root.

```bash
npm --prefix scripts install                                      # once
npm --prefix scripts run pack:build -- --limit 200 --id test-pack # quick check that the pipeline works
npm --prefix scripts run pack:build                               # the full Vital Articles level 5 pack
npm --prefix scripts run pack:push -- build/knowledge-pack/<id>.sqlite --package team.sopa.boar.debug  # a USB-connected debug build
npm --prefix scripts test                                         # the tools' unit tests
```

- A full level 5 build takes hours (downloading about 50k introductions, then embedding).
  Run it in the background and let it resume if interrupted: every step is cached under
  `build/knowledge-pack/<id>/`.
- Packs must be embedded with the app's search model (`assets/models/embedding.gguf`,
  checked by SHA-256). The app ignores packs built with another one.
- Don't commit `.sqlite` packs to git. They go to a release asset (see the guide).

## Common pitfalls

- **CMake can't find `llama.cpp` or `zstd`**: the submodules are missing. Run
  `git submodule update --init`.
- **NDK or CMake not found**: install exactly NDK `27.1.12297006` and CMake `3.22.1` with
  the SDK manager.
- **`INSTALL_FAILED_UPDATE_INCOMPATIBLE`**: the APK is signed with a different key than
  the installed BOAR. Uninstalling deletes the models; ask first, or build with the right
  key, or install as a separate app (`assembleDebug`, or `-Pboar.appIdSuffix=.labs`).
- **A Labs page says the engine is missing**: the `jniLibs` weren't built, or the build
  wasn't experimental. See "Boar Labs engines".
- **Don't run destructive git commands to fix a build** (`git clean -fdx`, force-pushes,
  deleting submodules) without checking `git status` first and understanding why the
  build failed.
