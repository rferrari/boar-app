# Plugins

Plugins (code name: labs; ids, folders, classes and `plugin.properties` keep it) is the native app's room for experiments. Each experiment ("lab") is a **plugin**: one folder that the build
finds by itself. Adding a lab is adding a folder; removing it is deleting the folder. Nothing outside the folder changes,
except for a lab whose tool answers instantly: it also gets one line in `AnswerTools.speaker` (`LabHooks.kt`), so the
chat shows the lab, not BOAR, as the one that answered (see [The LabPlugin interface](#the-labplugin-interface)).

Labs only exist in builds made with `EXPERIMENTAL_FEATURES=true` (the repo's `.env`, the environment, or
`-Pboar.experimentalFeatures=true`). The 2.0.0 releases are built that way. In those builds the master switch
**Settings → Plugins** starts on, and each lab has an on/off switch in the Plugins list and on its
page. A lab is off unless it is in the default-on list (`engine/.../labs/LabDefaults.kt`, `ON`): only LIVE or BETA labs
go there, which `LabDefaultsTest` checks. A switch the user flipped stays as they set it. The menu item and the list
show in every profile (adam, 23 Nov); Boar Labs' own settings (the master switch, the waiting animation) are Pro's. A
lab that is on works in every profile. A build without the flag has none of this.

A release build (any build whose tasks aren't all Debug or Devtest, or `-Pboar.labs.released=true`) includes only the labs listed in
`android-native/app/src/labs/released.txt`, each with the engine tests that cover it (`id: TestClass TestClass`); its
code and executables (jniLibs) are built only for those. A classified teaser with no code always ships; one with code ships as a
teaser only unless listed. `LabManifestTest` fails when a listed lab has no tests, a named test doesn't exist, or a lab
that starts on isn't listed. A new lab ships once it has tests and a line there; debug builds keep every lab.

## The rules every lab follows
- Runs on the phone, offline. No network calls except downloading the lab's own model when the user asks (Big Boar,
  Designer), and BOAR Remote's calls to a computer the user paired, on their own network only: it sends questions with
  the chat's earlier messages (`RemoteRoute` says which), and copies knowledge packs from it. No other uploads, no share
  buttons: anything else that leaves the phone goes through Android's Save-as, where the user picks the place.
- Never touches the chat's model while it's answering (`AnswerRef.chatBusy`).
- Erases what it made when the user erases their data (see [Erase](#erase)).
- English and Portuguese strings for everything it shows.

## How a question flows

The order in `ChatViewModel.send` (`android-native/app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt`) and
`AnswerPath` (`engine/…/routing/AnswerPath.kt`):

1. **The tool slot.** Skipped for a recap or summary of this chat, and once after "Ask BOAR instead". Otherwise the
   enabled labs' `answerTool`s run in order: Cohazard first, then Polyglot, then the rest in grid order. The first
   that answers wins. With Deep Research on, only a safety answer (`safety-*`) is kept.
   - `ToolResult.Instant`: shown as the answer. No model loads, and the rest is skipped.
   - `ToolResult.Context`: the model reads it after the system prompt (on the default and adaptive paths).
2. **The remote slot.** Only while a computer is paired (`remoteAnswer`, BOAR Remote). An ordinary question goes to it
   whole and its answer streams in, numbered sources included: no style, length limit or check of the phone's applies.
   Never sent: a question a plugin answered or has context for (a CO safety answer is never replaced), "Ask BOAR", Deep
   Research, Personal Files and a recap of the chat; and the earlier turns stay behind when an earlier answer used the
   user's own files (`RemoteRoute`). When the computer isn't there, refuses, or its answer breaks off, the question goes
   on to the path below. The chat says who answered under each answer.
3. **The path.** Small talk ("hi", "thanks") takes the plain pipeline, even with Deep Research or adaptive routing on.
   Then Deep Research if it is on; then a recap of the chat; then adaptive routing if it is on (and the active model
   runs on BOAR's own engine); else the default path (the plain pipeline: search, then the model).
4. **The check slot.** After the model, on the default and adaptive paths only, the enabled labs' `answerCheck`s
   (Guard) may repair the answer. Never after an instant answer, Deep Research, a recap, "Ask BOAR instead", or a
   stopped, timed-out, failed or empty answer.

**Personal Files** (the answer style `personal`, `engine/…/answer/PersonalFiles.kt`) changes all three: in the tool slot
only a safety answer (`safety-*`) is kept, as under Deep Research; Deep Research and adaptive routing are off, so a
question takes the default path (a recap of the chat still works); and the check slot is skipped. Search covers only
the user's own collections (`RetrievalParams.ownOnly`: no library, no packs), and the parts it finds go to the model
whole while they fit the context. When nothing is found, the chat writes "I couldn't find this in your Personal Files."
without calling the model. Search stages (`PipelineStages`) still run; they only see the user's parts.

## A lab's folder

```
android-native/app/src/labs/plugins/<folder>/        usually the id; Designer is plugins/designer with id=image
  plugin.properties                    required
  java/team/sopa/boar/labs/<id>/…      the lab's code (a LabPlugin object)
  res/values/strings_lab_<id>.xml      English strings
  res/values-pt/strings_lab_<id>.xml   Portuguese strings
  jniLibs/arm64-v8a/lib*.so            optional executables; gitignored, built by a script
```

The build (`app/build.gradle.kts`) scans `src/labs/plugins/*/plugin.properties`, adds each folder's `java/`, `res/`
and, in experimental builds, `jniLibs/` to the app, and writes the registry the app reads (`LabRegistry.ALL`, in
`build/generated/labsRegistry`). **Folders whose name starts with `_` are skipped.** Use them for templates or for a lab
you're parking.

**Renaming a folder keeps the id.** The id is in users' saved preferences (`<id>.*`), the route `lab:<id>`,
`released.txt`, evaluation requests (`"labs":[ids]`) and the string keys `native.labs.<id>.*`, so a rename moves the
folder and the Kotlin package only. `plugins/designer` (Boar Designer) holds `id=image`. Its gitignored `jniLibs/`
moves with the folder on disk (`git mv` takes it along); check that the script that builds it writes to the new path.

### plugin.properties

```properties
# Boar Labs plugin (docs/PLUGINS.md)
id=pulse                                         # unique; usually the folder name, kept when a folder is renamed
object=team.sopa.boar.labs.pulse.DevicePulseLab  # the LabPlugin object…
order=20                                         # grid position (lower first; ties by id)
```

Set `object=` (a working lab), `classified=<emoji>` (a teaser: a locked tile, nothing runs), or both:

```properties
id=signboard
classified=📷
order=90
```

With **both**, the lab is built and kept as a teaser in normal builds; a builder brings it out with
`-Pboar.labs.declassify=<id>` (comma-separated ids). The Daily Quiz ships this way:

```properties
id=dailyQuiz
object=team.sopa.boar.labs.dailyquiz.DailyQuizLab
classified=❔
order=80
```

The build stops with a clear error if two folders use the same `id`, or if neither `object` nor `classified` is set. A folder named after its id is
the convention, not a rule (`plugins/designer` holds `id=image`).

A released lab that runs its own engine names its files in `plugin.properties` (`engines=libsdcli.so,libsdcli_i8mm.so`
for Designer): they are gitignored, so a release built from a fresh checkout would leave them out without a word, and
`scripts/check-release-apk.sh` fails such an APK. A lab under review (`LabStatus.REVIEW`) that runs its own engine also sets `review=true`. Its `jniLibs` then stay out of every APK. Google Play Protect blocks an APK that bundles executables it doesn't trust, so only the engines of labs in use ship. Example: colibri.

A plugin that needs a permission or a screen of its own keeps an `AndroidManifest.xml` in its folder: it is merged only
into experimental builds that have the plugin, so no other build asks for it (`plugins/remote`: the camera and the
pairing screen). `unlisted=true` keeps the strings and pictures of a plugin that isn't announced out of builds without it.

### Strings

String keys follow `native.labs.<id>.<name>`, written in XML as `native_labs_<id>_<name>`. Every lab needs:

| Key | Shown |
|---|---|
| `native_labs_<id>_title` | Tile and page title |
| `native_labs_<id>_body` | One line under the title |
| `native_labs_<id>_review`, `native_labs_<id>_reviewShort` | Only for status `REVIEW` (see below) |

Put them in `res/values/strings_lab_<id>.xml` and `res/values-pt/strings_lab_<id>.xml`, with `formatted="false"`, and
escape apostrophes (`\'`). Read them in code with `t("native.labs.<id>.<name>")`.

## The LabPlugin interface

`android-native/app/src/labs/java/team/sopa/boar/labs/LabPlugin.kt`. Everything except `id`, `emoji` and `status` has a
do-nothing default, so a lab only overrides what it uses.

```kotlin
object MyLab : LabPlugin {
    override val id = "mylab"
    override val emoji = "🧪"
    override val status = LabStatus.BETA

    @Composable override fun Content() { /* the lab's page, under the shared header */ }
}
```

| Member | Slot | What it does |
|---|---|---|
| `id`, `emoji`, `status` | — | Identity; `id` is the route (`lab:<id>`), the string prefix, the switch key |
| `Content()` | **Page** | The lab's screen inside Plugins, under the shared header (title, status, Enabled switch) |
| `answerActions(a: AnswerRef)` | **🧩 under an answer** | Rows in the one 🧩 sheet under each finished answer. Return `LabAction(emoji, label, done, enabled, onClick)` |
| `AnswerExtra(a: AnswerRef)` | **Under an answer** | Something shown under a finished answer, above its footer (e.g. an illustration) |
| `HeaderBadge(go)` | **Chat header** | A small badge at the top of the chat; `go("lab:<id>")` opens the lab |
| `engine` | **Engine** | An `EngineProvider`: models this lab runs on its own engine (see [Engines](#engines)) |
| `catalogModels` | **Model Catalog** | `PluginModel(asset, noteKey)`s: models this lab downloads for itself, not answer models (see [Plugin models](#plugin-models)) |
| `answerTool` | **Before the model** | An `AnswerTool` (`plugins/AnswerTools.kt`): sees the question and the chat's earlier turns first and returns `ToolResult.Instant` (the answer itself, shown and saved with no model call) or `ToolResult.Context` (text the model reads after the system prompt), or null to pass (example: `plugins/calc`). The chat and the device evaluation use it, not Deep Research, except safety tools (`safety-*`, e.g. Cohazard); never for a recap of the chat or after "Ask BOAR instead". The receipt keeps the tool's name. Give it the lab's prefix (`<id>-…`) and map that prefix to the lab in `AnswerTools.speaker` (`LabHooks.kt`), or the instant answer shows as BOAR's own. One that throws is skipped |
| `answerCheck` | **After the model** | An `AnswerCheck` (`plugins/AnswerChecks.kt`): reads a model's finished answer with its question and returns a `Repair` (the text that replaces it, and a name for the receipt) or null to leave it (example: `plugins/guard`). Only the chat's default and adaptive paths, before the answer is saved; never a tool's instant answer, Deep Research, or a stopped, timed-out or failed answer. One that throws is skipped |
| `recognizes(query)` | **When off** | True for this lab's questions. With the lab off, the chat says under the model's answer that the lab could have answered it (example: `plugins/lunar`) |
| `remoteAnswer` | **Instead of the model** | A `RemoteAnswerer` (`plugins/RemoteAnswers.kt`): a computer the user paired answers the whole question, or returns `RemoteAsk.Outcome.Phone` and the phone does (example: `plugins/remote`) |
| `credits` | **About** | Libraries this lab brings, name to licence, listed only in a build that has it |
| `searchStage` | **After search** | A `SearchStage` (`plugins/PipelineStages.kt`): reorders or filters the passages for every answer (a reranker). It gets twice the usual number to choose from and returns at most `topK`; one that throws is skipped |
| `eraseUserData(context, scope)` | **Erase** | Delete what the lab made (see [Erase](#erase)) |

A slot is only filled while Labs is on and the lab is enabled (`LabRegistry.active`). With Labs off every slot is
empty, and the app behaves as if Labs didn't exist. `catalogModels` is the exception: see [Plugin models](#plugin-models).

### What a lab gets about an answer: AnswerRef

`android-native/app/src/main/java/team/sopa/boar/plugins/AnswerRef.kt`: `id`, `sessionId`, `question`, `text` (as
shown, citations cleaned), `sources` (title to source), `chatBusy` (the model is answering: don't start a generation of
your own now), `model` and `tokPerSec` (from the answer's receipt). The app knows the slots, never the plugins.

### Settings a lab keeps

`LabPrefs` (SharedPreferences "labs"): `enabled(id)` for the lab's switch, and `string(key)` / `putString(key, value)`
for small settings. Keys are prefixed with the lab id by convention (`image.style`). `putString` also writes a line to
the debug log (`setting labs.<key>`); measurements that aren't settings should use a key the logger skips, or their own
file.

`LabContext.app` is the application context, for code that runs outside a screen (engines, workers).

## Status

| `LabStatus` | Tile | Use when |
|---|---|---|
| `LIVE` | green | It works well |
| `BETA` | cyan | It works, still rough |
| `ALPHA` | amber | Early; starts off (never in the default-on list) |
| `REVIEW` | amber, with `⚠ reviewShort` under the title | It works but was **measured** short of usable (too slow, unreliable). The page opens with an amber `⚠ review` warning, then the lab works as normal, unless it also sets `review=true`: then its engine is left out, the page stays open to read, and it can't answer. Example: colibri, "under 1 tok/s". |
| `CLASSIFIED` | dim, locked, description struck through | A teaser; set with `classified=` in plugin.properties |

The grid shows live, then beta, alpha, under review and classified labs, in plugin.properties order within each.

## Executables

Some labs run a program of their own (Designer's `sd-cli`, Big Boar's `bmoe-cli`). Android only lets an app run
files it extracted from its native library folder, so they ship as `lib<name>.so` in the lab's
`jniLibs/arm64-v8a/`, which is gitignored and built by a script:

| Script | Builds |
|---|---|
| `scripts/build-sd-cli.sh` | Designer's `libsdcli.so`, `libsdcli_i8mm.so` |
| `scripts/build-lab-engines.sh` | `libbmoe_cli.so` (Big Boar), `libcolibri_olmoe.so` (Boar Wisp) |

Rules:
- **Link statically,** or at least never ship a library named like the app's own (`libllama.so`, `libggml*.so`,
  `libc++_shared.so`). Two files with the same name can't both be packaged. `build-lab-engines.sh` checks this with
  `llvm-readelf`.
- Run it as its own process with `labs/engines/EngineProcess.kt` (start, stdin, stdout lines and binary frames,
  stop). If it crashes or runs out of memory, only the lab goes down.
- Executables ship only in experimental builds, unless `-Pboar.labs.executables=false` leaves them out
  (`boar.labs.imageEngine=false` is the old name).

## Engines

A lab can make the chat answer with another engine. Implement `EngineProvider`
(`app/src/main/java/team/sopa/boar/plugins/EnginePlugins.kt`) and return it from `engine`:

```kotlin
object MyEngineLab : LabPlugin, EngineProvider {
    override val id = "myengine"
    override val emoji = "🦣"
    override val status = LabStatus.BETA
    override val engine: EngineProvider get() = this
    override val engineLabel = "My Engine"          // Models screen: "My Engine engine · streams from storage"
    override val engineEmoji get() = emoji
    override fun models() = listOf(MODEL)            // CatalogAsset with engine = "myengine", externalPath = …
    override suspend fun load(asset: CatalogAsset, params: EngineParams): TextModel? = …
}
```

- `models()` returns catalog entries with `engine = <id>` and, for a file copied over USB, `externalPath`. The app
  lists them in Models next to its own models. It never downloads or deletes them. Adaptive routing skips them.
- `load()` returns a `TextModel` (`engine/…/Engine.kt`): `formatChat`, `generate` (a flow of pieces, then one `Done`
  with the measurements), `cancel`, `close`. The app's own `LlamaSession` implements the same interface, so the chat,
  Stop, Deep Research, sources and the debug log work unchanged.
- Buffer the output without limit (`.buffer(Channel.UNLIMITED)`), so no piece of an answer is dropped.
- After Stop, drain what the stopped request still prints before starting the next one (see `BmoeModel.drain`).
- Override `isGenerating` so memory release never cuts an answer. BOAR frees a Labs engine's process on critical
  memory pressure or after 5 minutes idle in the background (`BoarServices.onTrimMemory`/`onBackground`), never on a
  plain app switch; the next answer loads it again.
- Examples: `plugins/bmoe` (BigMoeOnEdge, JSON lines) and `plugins/colibri` (a framed text protocol).

## Plugin models

A lab that downloads a model for itself (Designer's drawing model, SDXS-512, 683 MB) declares it in `catalogModels`:

```kotlin
override val catalogModels = listOf(PluginModel(ImageLab.MODEL, "native.labs.image.catalogNote"))
```

- The Model Catalog lists it under **Plugin models**, after the answer models and outside the sort and filter, tagged with
  the lab's name. The user downloads it there (size shown; a model that doesn't fit says how much space is missing) and
  removes it with 🗑. A removed model stays listed with Download, a reference to get it back.
- Listed while the lab is in the build (released labs, not a locked teaser), switched on or off: an off lab's model can
  still be removed, and its card says the lab is off. With Boar Labs' master switch off, only a model still on the phone
  is listed (`engine/…/labs/PluginModelList.kt`).
- One state for every screen: `plugins/PluginModels.kt` downloads (the catalog's `AssetStore`: storage check, resume,
  sha256), cancels and removes, in its own scope. The lab's own page calls the same functions and collects
  `PluginModels.states`, so a removal in the catalog shows on the page and back.
- These models are never in `BoarServices.catalog`: the chat, setup and Evaluation don't see them. Keep the asset's id and
  file name stable, or downloads already on phones stop counting.

Designer's page asks before downloading (size and licence note), then shows the progress with Cancel; its settings sheet
(the sliders) downloads it again after a removal. The chat's 🎨 Illustrate follows what's missing
(`engine/…/labs/DesignerReady.kt`): in a build without the engine (`libsdcli*.so`) it isn't in the 🧩 sheet at all; without
the model it opens Designer's page (`LabAction.opensPage`), where the download is.

## Erase

`eraseUserData(context, scope)` runs for **every** lab, switched on or not (`UserData.erase`), when:

| Scope | When | Delete |
|---|---|---|
| `CHATS` | Settings → Clear All Chat History | What came from chats (illustrations, the Press basket) |
| `EVERYTHING` | Forgot the PIN → Erase | Everything the lab made for the user (Designer's gallery too) |

Delete files even if they can't be read, and reset any state the lab keeps in memory. Downloaded models stay.

## Building and trying a lab

```bash
cd android-native
./gradlew :app:assembleRelease -Pboar.experimentalFeatures=true   # add -Pboar.allowDebugLog=true for the debug log
adb install -r app/build/outputs/apk/release/boar-*.apk
```

On the phone, check that the master switch in Settings → Plugins is on, then open the menu → Plugins ⚛️ → your lab.

To leave a lab out of one build without deleting it, use `-Pboar.labs.hide=<id>,<id>`. To park it, rename its folder to
start with `_`.

## Shared pieces
- `LabsScreen.kt`: the grid, the console, `LabScaffold` (each lab's header and Enabled switch), `StatusChip`.
- `LabHooks.kt`: what the app calls (menu entry, routes, Settings row, the slots, the engine and erase hooks).
- `MatrixRain.kt`: green falling code, for "the phone is working on it" (Designer uses it while drawing).
- Framework strings: `src/labs/res/values{,-pt}/strings_labs.xml`.
