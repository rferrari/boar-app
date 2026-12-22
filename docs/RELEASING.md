# Releasing the Android APK

Release APKs of the native app (`android-native/`) are built locally, on the machine that
holds the release key, and checked before upload. The 2.0.0 candidates were published as
GitHub pre-releases (`v2.0.0-rc1`, `v2.0.0-rc2`); `v2.0.0` is a release.

The flow: changes land on `main` through pull requests. A release is the tag on `main` and the
GitHub release; `v2.0.0` became the Latest release when it was tagged.

## Once: the key

The key and its passwords live in `~/.gradle/gradle.properties`, never in the repo
([AGENTS.md](../AGENTS.md#signing)):

```properties
BOAR_UPLOAD_STORE_FILE=/path/to/boar-release.jks
BOAR_UPLOAD_KEY_ALIAS=...
BOAR_UPLOAD_STORE_PASSWORD=...
BOAR_UPLOAD_KEY_PASSWORD=...
```

Without them the release build is debug-signed. That is fine for your own phone, but it
can't install over an official BOAR and must never be uploaded.

Keep an offline backup of `boar-release.jks`. BOAR isn't on Google Play, so a lost or
leaked key can't be replaced: a new key means every user uninstalls and loses their
models.

## Each release

1. **Version.** `versionCode` in `android-native/app/build.gradle.kts` must be higher than
   the last published release, or the APK won't install over it (2.0.0-rc1 is
   `versionCode` 4, 2.0.0-rc2 is 5, 2.0.0 is 8, 2.1.0 is 9, 2.2.0 is 10, 2.3.0 is 11, 2.3.1 is 12, 2.3.2 is 13). The release is built before
   its tag exists, so the build command names it (`-Pboar.versionName=2.3.0`, step 3); without it git names the build
   after the last tag (`2.3.0-14-ga85125c`). The release APK is named after it (`boar-2.3.0.apk`).

2. **Review the prompts and the guide** (adam, 30 Nov; Caldo BOAR-116 logs each review). Before the build, read
   these against what this release changed (new or renamed features and settings, removed screens, new plugins):
   - the answer prompts (`android-native/app/src/main/assets/boar-data/personalities.json`, and RagPure.kt's context and
     grounding instructions);
   - the BOAR guide (`assets/boar-guide/en.md`, `pt.md`).

   Then ask the release candidate "What is BOAR?", "What can you do?", "Quem é você?" and "How do I turn on plugins?".
   The answers must match the release. A changed prompt ships only after a bench run.

3. **Build.** No `.env` with `EVAL_SHARING=true`: the release has no Share button and never
   contacts the results server.

   ```bash
   cd android-native
   ./gradlew assembleRelease -Pboar.experimentalFeatures=true -Pboar.versionName=2.3.0
   ./gradlew --stop
   ```

4. **Check the signer.** The certificate SHA-256 must be the release key's,
   `7cf514f9ab8253cbd78eb7d112d66fd05c2ad27e6fc987bf8f3276a7eedf1f01`:

   ```bash
   apksigner verify --print-certs app/build/outputs/apk/release/boar-2.3.0.apk
   ```

   `scripts/check-release-apk.sh <apk>` checks the same signer, the application id
   (`team.sopa.boar`), the `versionCode`, and that every released lab's engine (`engines=` in its `plugin.properties`)
   is in the APK, and exits 1 on any mismatch. The engines are gitignored: build the release in a checkout that has them
   (AGENTS.md, "Boar Labs engines"). A build signed with the release key already stops without them. 2.3.0 shipped
   without Designer's.

5. **Hash it.** From `android-native/`, copy the APK out under its own name and write
   `SHA256SUMS` beside it (the README tells users to check `sha256sum -c SHA256SUMS`):

   ```bash
   mkdir -p ../dist && cp app/build/outputs/apk/release/boar-2.3.0.apk ../dist/
   (cd ../dist && sha256sum boar-2.3.0.apk > SHA256SUMS)
   ```

6. **Install it on a phone over the previous release** (no uninstall; for 2.2, the first
   `team.sopa.boar` release, install it beside the old `team.sopa.aoair` app instead), and check that
   setup, a chat answer and About (version, commit, build date) work.

   **Offline APKs (optional; 2.0.0, 2.1.0 and 2.2.0 have none, and README says so).** Only when a
   release ships them: rebase `feat/offline-bundle` on the release commit, then, from the repository root of that branch (not `android-native/`), build each one
   with the main APK's version name (without it the script takes the last tag's), then name
   them and add their hashes to `SHA256SUMS`:

   ```bash
   BOAR_VERSION_NAME=2.3.0 scripts/build-offline-apk.sh release
   BOAR_VERSION_NAME=2.3.0 BOAR_OFFLINE_MODEL=qwen3-4b-instruct-2507-q4km scripts/build-offline-apk.sh release
   # -> build/boar-offline.apk, build/boar-offline-qwen3-4b-instruct-2507-q4km.apk
   cp build/boar-offline.apk boar-v2.3.0-offline-arm64.apk
   cp build/boar-offline-qwen3-4b-instruct-2507-q4km.apk boar-v2.3.0-offline-qwen3-4b-arm64.apk
   sha256sum boar-v2.3.0-offline-arm64.apk boar-v2.3.0-offline-qwen3-4b-arm64.apk >> dist/SHA256SUMS
   ```

   Check each with `scripts/check-release-apk.sh` (its default mode: the offline APK is
   `team.sopa.boar` too), and test a first launch in airplane mode. The 1.7B one goes on
   GitHub and Hugging Face (`BOAR-App/boar-offline`), the 4B one on Hugging Face only (over
   GitHub's 2 GiB per file).

   **Reviews, last.** After the team's reviews and a free CodeRabbit run with no findings
   (`cr review --agent --base main`), run a CodeRabbit Deep Scan on the release pull request,
   and fix what holds up before tagging.

7. **Tag and publish.**

   ```bash
   git tag v2.3.0 <commit>
   git push origin v2.3.0
   gh release create v2.3.0 --title "BOAR 2.3.0" dist/boar-2.3.0.apk dist/SHA256SUMS
   ```

   With offline APKs, also attach the 1.7B one to the release and upload both to Hugging Face:

   ```bash
   gh release upload v2.3.0 boar-v2.3.0-offline-arm64.apk dist/SHA256SUMS --clobber
   hf upload BOAR-App/boar-offline boar-v2.3.0-offline-arm64.apk
   hf upload BOAR-App/boar-offline boar-v2.3.0-offline-qwen3-4b-arm64.apk
   hf upload BOAR-App/boar-offline dist/SHA256SUMS
   ```

   The Hugging Face upload needs a login with write access to `BOAR-App` (`hf auth login`);
   never put the token in a file or a message.

   Write the notes on the release. For a release (not a candidate), leave out `--prerelease` so it becomes
   Latest.

## The GitHub Actions workflow

`.github/workflows/release-apk.yml` can also build, check and draft a release from
`main`, with the key stored as secrets of a GitHub environment named `release` that only
`main` can use. The 2.0.0 candidates are not built this way (its tag check accepts only
`vX.Y.Z`, not `-rc` tags). To set it up, put the four
values above in that environment as `BOAR_UPLOAD_KEYSTORE_B64` (the `.jks`, base64),
`BOAR_UPLOAD_KEY_ALIAS`, `BOAR_UPLOAD_STORE_PASSWORD` and `BOAR_UPLOAD_KEY_PASSWORD`,
then run Actions → Release APK with a tag. The workflow has no `.env`, so its build has
`EVAL_SHARING` off.
