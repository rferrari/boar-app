# Building and developing BOAR

BOAR is a native Android app in `android-native/`. The build, its flags, signing, tests and
the on-phone evaluation are in [AGENTS.md](../AGENTS.md). In short:

```bash
git clone --recursive https://github.com/rferrari/boar-app.git
cd boar-app/android-native
./gradlew assembleDebug                 # id team.sopa.boar.debug, installs beside a release BOAR
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :engine:testDebugUnitTest     # engine unit tests, no device needed
./gradlew --stop
```

Needs JDK 17 and an Android SDK with NDK `27.1.12297006` and CMake `3.22.1`.

Add `-Pboar.experimentalFeatures=true` to build Boar Labs in, as the 2.0.0 releases are
(`EXPERIMENTAL_FEATURES=true` in `.env` does the same). How labs work:
[PLUGINS.md](PLUGINS.md).

## Package names

Scripts that talk to a phone over adb need the application id of the build you
installed:

| Build | Application id |
|---|---|
| Release (`assembleRelease`) | `team.sopa.boar` |
| Debug (`assembleDebug`) | `team.sopa.boar.debug` |
| Labs beside BOAR (`-Pboar.appIdSuffix=.labs`) | `team.sopa.boar.labs` |
| Instrumented tests (`devtest`) | `team.sopa.boar.devtest` |

For example `npm --prefix scripts run pack:push -- <pack.sqlite> --package team.sopa.boar.debug`
(pack:push needs a debuggable build), and the evaluation runner's component
`team.sopa.boar/team.sopa.boar.bench.BenchActivity` for a release build
([DEVICE_EVALUATION.md](DEVICE_EVALUATION.md)).

## Checking an APK's network surface

`RELEASE_VARIANT=downloader scripts/offline-proof.sh <apk>` audits an APK with
`scripts/audit-apk.py`: its permissions, and whether it holds Play Services or tracker
classes. `scripts/netstats-uid.sh team.sopa.boar` prints the traffic Android counted for
the installed app.

The build tools in `scripts/` (knowledge packs, evaluation reports) are Node scripts with
their own `scripts/package.json`: `npm --prefix scripts install`, then run them from the repo
root.

## iOS

The iPhone and Mac app is its own repository,
[sopa-agency/boar-ios-app](https://github.com/sopa-agency/boar-ios-app). This repository is Android
only. The 1.x Expo app's iPhone UI is kept as the tag
[`archive/ios`](https://github.com/rferrari/boar-app/tree/archive/ios).

## Testing result sharing

Evaluation › Share results is built in only with `EVAL_SHARING=true` in `.env` (or the
environment, or `-Pboar.evalSharing=true`), next to the two `EXPO_PUBLIC_SUPABASE_*` values.
It's off by default since Oct 19, 2026: the server's address isn't built in, and runs stay on
the phone as files.

Sharing only works from a release build signed with BOAR's release key: the server checks the
phone's hardware-key attestation, and debug-signed builds are refused. Build a release APK with
the key in `~/.gradle/gradle.properties` (AGENTS.md › Signing):

```bash
cd android-native
./gradlew assembleRelease -Pboar.evalSharing=true
adb install -r app/build/outputs/apk/release/boar-*.apk   # application id team.sopa.boar
```

A debug-signed release build has the same application id but a different key, so Android won't
install one over the other: uninstall first, which deletes the downloaded models (copy them out
and import them from files to avoid downloading them again).

The share flow and limits: [RESULTS_SCORE.md](RESULTS_SCORE.md#what-is-sent). The server and
its moderation are in their own repository, `sopa-agency/boar-evaluation` (private).
