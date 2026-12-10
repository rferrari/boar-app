---
name: boar-release-gate
description: Check the commits since the last release tag before tagging a new BOAR Android release, and say READY or NOT READY TO TAG with findings. Use when someone is about to tag, publish an APK, or asks whether main is ready to release.
---

# Release gate

The release steps themselves are in `docs/RELEASING.md`. This skill checks a candidate before the tag, and reports. It
doesn't tag, push or publish anything: a maintainer does, after reading the report.

Find the range from the candidate, not from `HEAD`: `git describe --tags --abbrev=0 <candidate>^` gives the last tag
before it. Check that this tag is the last **published** release (`gh release list`), then review
`<tag>..<candidate>`.

## The checks

**1. The version.**
- `versionCode` in `android-native/app/build.gradle.kts` must be **higher than the last published release**. The same
  number won't install over it for everyone.
- `versionName` comes from `-Pboar.versionName`; without it, from `git describe` (`2.2.0-14-ga85125c` after the tag). The release build must pass it, so the APK is named `boar-<version>.apk`, not after a commit.

**2. The build flags.**
- The release is built with `-Pboar.experimentalFeatures=true`. Without it, the plugins are missing.
- Results sharing is off in the build. It turns on from any of: `EVAL_SHARING=true` in `.env`, `EVAL_SHARING=true` in
  the environment, or `-Pboar.evalSharing=true` (AGENTS.md, "Build flags"). Check all three on the machine that builds
  the release; a release never contacts the results server.

**3. The signer.**
- Without the upload-key properties in `~/.gradle/gradle.properties`, Gradle signs the release with the debug key and
  says nothing.
- Check the APK that will be published:
  ```bash
  apksigner verify --print-certs <apk>
  scripts/check-release-apk.sh <apk>     # signer, application id, versionCode; exits 1 on a mismatch
  ```
- The certificate SHA-256 must be the release key's. Upstream's is in `docs/RELEASING.md`. A fork checks its own:
  `RELEASE_SIGNER=<your certificate SHA-256> scripts/check-release-apk.sh <apk>`.
- Never put a key path or a password in the report.

**4. What changed since the last tag.** Diff the range, and read every change to:
- `AndroidManifest.xml`: permissions, exported components, `allowBackup`;
- gradle files and the version catalog: new dependencies, versions, build flags;
- binaries (`.so`, `.jar`, `.aar`, model or pack files) and git submodules;
- network code and URLs: any new host the app can reach;
- anything that runs a process or opens files outside the app's storage.

Each one gets a line in the report, even when it's fine.

**5. Plugins.** Every plugin in `android-native/app/src/labs/released.txt` has its tests, and they pass:

```bash
cd android-native
./gradlew :engine:testDebugUnitTest --rerun    # includes LabManifestTest and LabDefaultsTest
./gradlew :app:compileDebugKotlin -Pboar.experimentalFeatures=true
./gradlew --stop
```

**6. The in-app guide matches the app.** BOAR answers questions about itself from
`android-native/app/src/main/assets/boar-guide/en.md` and `pt.md`. Check every screen, setting and menu path the
range moved or renamed against both files.

**7. The docs name the right version.** README, AGENTS.md and `docs/RELEASING.md` shouldn't call an older
pre-release the current one.

**8. Upgrade.** Install the new APK over the last release on a phone, without uninstalling. Downloaded models,
settings and chats must still be there. See AGENTS.md, "Common pitfalls", for the signing mismatch.

**9. The checksum.**
- The APK's SHA-256 is published with it: a `.sha256` file or a `SHA256SUMS` in the release.
- It's the hash of the exact file uploaded.

## Report

- The range (last tag..candidate), and what you ran.
- Findings, each with an id, a severity (blocker, high, medium, low, info) and file:line, and what to do.
- **NOT checked**, for example:
  - a phone;
  - the real signed APK (if you only had the code);
  - an upgrade on a real install;
  - TalkBack.
- The last line: **READY TO TAG** or **NOT READY TO TAG**, and the blockers if not.

Use `.agents/skills/boar-validate/SKILL.md` for any fix in the range that claims to close a known issue.
