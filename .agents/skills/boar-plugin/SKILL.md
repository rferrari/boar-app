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
`android-native/engine/src/main/java/team/sopa/boar/engine/...`, where JVM tests run without a phone. A release
requires this: `LabManifestTest` checks that each test named for your plugin uses engine code your plugin calls.

Worked example, the smallest real plugin: **Calculator** (`id=calc`).
- The plugin: `android-native/app/src/labs/plugins/calc/java/team/sopa/boar/labs/calc/CalcLab.kt` (one object, one
  `answerTool`).
- The logic: `engine/src/main/java/team/sopa/boar/engine/routing/LabTools.kt`.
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
order=70
```

- `id` must match the folder name: the build stops otherwise.
- Folders starting with `_` are skipped. Use one to park a plugin.
- The build finds the folder by itself (`app/build.gradle.kts`): no other file registers it.

## 3. The object

```kotlin
package team.sopa.boar.labs.<id>

import androidx.compose.runtime.Composable
import team.sopa.boar.labs.LabPlugin
import team.sopa.boar.labs.LabStatus
import team.sopa.boar.plugins.AnswerTool
import team.sopa.boar.plugins.ToolResult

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

## 4. Strings, English and Portuguese

- Keys: `native_labs_<id>_title` and `native_labs_<id>_body`, plus any your page uses, in both
  `res/values/strings_lab_<id>.xml` and `res/values-pt/strings_lab_<id>.xml`.
- Write them with `formatted="false"` and escape apostrophes (`\'`). Read them in code with
  `t("native.labs.<id>.<name>")`.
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

Run:

```bash
cd android-native
./gradlew :engine:testDebugUnitTest --rerun --tests '*LabManifestTest*' --tests '*PluginNamesTest*'
./gradlew :engine:testDebugUnitTest            # the whole engine suite
./gradlew :app:compileDebugKotlin -Pboar.experimentalFeatures=true
./gradlew --stop
```

## 7. Build and try it

```bash
cd android-native
./gradlew :app:assembleDebug -Pboar.experimentalFeatures=true
adb install -r app/build/outputs/apk/debug/*.apk   # installs beside a release BOAR, never over it
```

On the phone: Settings → Experimental → Plugins on, then the menu → Plugins → your plugin, and switch it on. An
`answerTool` runs on the next question in the chat.

Not covered here: plugins with their own engine or executables. See `docs/PLUGINS.md`, "Engines" and "Executables".
