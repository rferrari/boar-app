---
name: boar-plugin
description: Add a new plugin to the BOAR Android app (code name "lab"), from the folder to a release build. Use when asked to make a plugin, a tool that answers before the model, a check after the model, or anything new in the Plugins screen.
---

# Making a BOAR plugin

Plugins are experimental. The full reference is `docs/PLUGINS.md`; read it before changing anything outside your
plugin's folder. Ids, folders, classes and `plugin.properties` keep the code name "lab"; what the user reads says
"plugin".

## 1. Put the logic in the engine, not in the plugin

The plugin folder is thin: an object that wires your logic into a slot. Put the logic in
`android-native/engine/src/main/java/team/sopa/boar/engine/labs/` (as `MoonPhase.kt` and `PluginAnswers.kt` are),
with its test in `android-native/engine/src/test/java/team/sopa/boar/engine/labs/`. JVM tests run there without a
phone. A release
requires this: `LabManifestTest` checks that each test named for your plugin uses engine code your plugin calls.

Worked example, the smallest real plugin: **Calculator** (`id=calc`).
- The plugin: `android-native/app/src/labs/plugins/calc/java/team/sopa/boar/labs/calc/CalcLab.kt` (one object, one
  `answerTool`).
- The logic: `android-native/engine/src/main/java/team/sopa/boar/engine/routing/LabTools.kt`. Calculator is older:
  `LabTools` is a shared hub with special handling in `LabManifestTest`. Put a new plugin's logic in `engine/labs/`.
- The tests: `LabToolsCombinationTest`, `LabToolsCompoundTest` and `UnitBridgeTest` in `engine/src/test`.

## 2. The folder

```
android-native/app/src/labs/plugins/<id>/
  plugin.properties
  java/team/sopa/boar/labs/<id>/<Name>Lab.kt
  res/values/strings_lab_<id>.xml
  res/values-pt/strings_lab_<id>.xml
```

`plugin.properties`:

```properties
# Boar Labs plugin (docs/PLUGINS.md)
id=<id>
object=team.sopa.boar.labs.<id>.<Name>Lab
order=<a free number>
```

- Name the folder after the `id`. That's the convention, not a rule: `plugins/designer` holds `id=image`. The id is
  what matters (users' saved settings use it), so never change it once shipped. The build stops if two folders use the
  same id.
- `order` is the grid position. Pick a number no other `plugin.properties` uses (`grep -h ^order= android-native/app/src/labs/plugins/*/plugin.properties`).
- Folders starting with `_` are skipped. Use one to park a plugin.
- The build finds the folder by itself (`app/build.gradle.kts`): no other file registers it, with one exception (step 3).

## 3. The object

```kotlin
package team.sopa.boar.labs.<id>

import androidx.compose.runtime.Composable
import team.sopa.boar.engine.labs.<YourLogic>
import team.sopa.boar.labs.LabPlugin
import team.sopa.boar.labs.LabStatus
import team.sopa.boar.plugins.AnswerTool
import team.sopa.boar.plugins.ToolResult
import team.sopa.boar.ui.t

object <Name>Lab : LabPlugin {
    override val id = "<id>"
    override val emoji = "🧪"
    override val status = LabStatus.ALPHA

    // Before the model: return ToolResult.Instant (the answer itself, no model call),
    // ToolResult.Context (text the model reads first), or null to pass.
    override val answerTool: AnswerTool = AnswerTool { query, history -> /* your engine code */ null }

    @Composable override fun Content() { /* the plugin's page; see CalcLab for AnswerPage */ }
}
```

Every member of `LabPlugin` except `id`, `emoji` and `status` has a default
(`app/src/labs/java/team/sopa/boar/labs/LabPlugin.kt`). The other slots (`answerCheck`, `searchStage`,
`answerActions`, `engine`, `eraseUserData`…) are in the table in `docs/PLUGINS.md`.

- **Name the engine code by its full name somewhere in your plugin's sources.** Use an import
  (`import team.sopa.boar.engine.labs.<YourLogic>`) or an inline full name, as `LunarLab` does with
  `team.sopa.boar.engine.labs.PluginAnswers`. Don't use only a star import or a typealias. `LabManifestTest` finds the
  engine code a plugin calls by scanning its sources for full names; with neither, it reports "reaches no engine code"
  and the release check fails.
- **Name your tool's answers.** Give `ToolResult.Instant` a tool name with your own prefix (`"<id>-…"`).
- **Make the chat show your plugin as the speaker.** Add a line for that prefix to the `when` in
  `AnswerTools.speaker` in `app/src/labs/java/team/sopa/boar/labs/LabHooks.kt`:
  `tool.startsWith("<id>-") -> "<id>"`. Without it, your plugin's instant answer shows as BOAR's own. This is the one
  file outside your folder that a tool plugin changes.
- **`recognizes(query)`.** Override it to return true for your plugin's questions. When the plugin is off, the chat then
  says under the model's answer that it could have answered (see `LunarLab`).

## 4. Strings, English and Portuguese

- Keys: `native_labs_<id>_title` and `native_labs_<id>_body`, plus any your page uses, in both
  `res/values/strings_lab_<id>.xml` and `res/values-pt/strings_lab_<id>.xml`.
- Write them with `formatted="false"` and escape apostrophes (`\'`). Read them in code with
  `t("native.labs.<id>.<name>")`.
- The plugin page template `AnswerPage(...)`, as in `CalcLab`, reads `summary`, `exampleQ`, `exampleA`, `example1` to
  `example3` and `how`. Copy those keys from `plugins/calc/res/values/strings_lab_calc.xml`.
- An answer the plugin writes itself should be in the question's language. A Portuguese question gets a Portuguese
  answer, and your tests should check both. `team.sopa.boar.engine.routing.QueryContext.isPortugueseQuestion(query)` is
  how the app decides.
- Art is optional: `override val art` with a drawable in your folder's `res/drawable-nodpi/` (as Calculator's
  `lab_calc.webp`). Without it, the tile shows the emoji.
- The title must not start with "Boar", and no user-facing string may say "lab" or "labs" (`PluginNamesTest`).

## 5. The rules, as a checklist

- [ ] Offline. No network calls, except downloading the plugin's own model when the user asks.
- [ ] Nothing leaves the phone except through Android's Save-as, where the user picks the place. No uploads, no
      share buttons.
- [ ] Never starts a generation of its own while `AnswerRef.chatBusy` is true.
- [ ] Overrides `eraseUserData(context, scope)` if it stores anything. `CHATS` and `EVERYTHING` are in
      `docs/PLUGINS.md`, "Erase".
- [ ] English and Portuguese strings for everything it shows.

## 6. Tests and the release list

1. Write the engine tests first. Follow `.agents/skills/boar-tests/SKILL.md` (test names, fail first).
2. A release build includes only the plugins in `android-native/app/src/labs/released.txt`, one line each:
   `<id>: TestClass OtherTestClass`. Debug builds keep every plugin.
3. `LabManifestTest` (`engine/src/test/java/team/sopa/boar/engine/labs/`) fails when a listed plugin:
   - has no `object=`;
   - lists no tests;
   - names a test that doesn't exist, has no `@Test` that runs, or tests none of the engine code the plugin calls.
4. Default on: only `LIVE` or `BETA` plugins may join `LabDefaults.ON`
   (`engine/src/main/java/team/sopa/boar/engine/labs/LabDefaults.kt`). New plugins start as `ALPHA`, off.

Run, from the repo root first, then `android-native/`:

```bash
python3 .agents/skills/boar-tests/check_test_names.py android-native/engine/src/test
cd android-native
./gradlew :engine:testDebugUnitTest --rerun --tests '*LabManifestTest*' --tests '*PluginNamesTest*'
./gradlew :engine:testDebugUnitTest --rerun    # the whole engine suite; --rerun, because these tests read app files
./gradlew :app:compileDebugKotlin -Pboar.experimentalFeatures=true
./gradlew --stop
```

Debug builds compile every plugin with or without the flag; release builds need it.

## 7. Build and try it

```bash
cd android-native
./gradlew :app:assembleDebug -Pboar.experimentalFeatures=true
adb install -r app/build/outputs/apk/debug/*.apk   # installs beside a release BOAR, never over it
```

On the phone: in Settings → Plugins, check the master switch is on, then the menu → Plugins → your plugin, and switch
it on. An
`answerTool` runs on the next question in the chat.

Not covered here: plugins with their own engine or executables. See `docs/PLUGINS.md`, "Engines" and "Executables".
