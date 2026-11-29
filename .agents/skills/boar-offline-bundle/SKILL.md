---
name: boar-offline-bundle
description: Build BOAR's offline APK, which carries the answer model, the search model and the knowledge pack inside it, for a phone that never goes online. Use when asked for an offline, air-gapped or no-download build, or to bundle a different model.
---

# The offline APK

The normal APK downloads its models during setup. The offline APK carries them inside:
- the answer model, the search model and the Wikipedia Vital Articles pack;
- on first launch it unpacks and checks them;
- setup then needs no download.

The steps are in `docs/RELEASING.md`, "Offline APKs".

## First: the branch is behind

The offline packaging lives on the `feat/offline-bundle` branch, not on `main`. **That branch is at 2.0.0-rc2, many
commits behind `main`.** Rebase it on the commit you want to ship before building:

```bash
git switch -c my-offline origin/feat/offline-bundle
git rebase <release-commit>
```

Expect conflicts:
- `res/values*/strings_native.xml`: both sides add strings at the end. Keep both.
- `LabPlugin.kt`: both sides add interface members. Keep both.
- `ImageLabScreen.kt`: the Designer plugin moved from `plugins/image` to `plugins/designer` on `main`. Re-apply the
  branch's one-line `bundledAssets` change in the moved file.

Resolve them by reading both sides; don't take one side blindly. After the rebase:
- run the engine tests and `:app:compileDebugKotlin -Pboar.experimentalFeatures=true`;
- then build.

## Build

From the repository root of the rebased branch (not `android-native/`), with the release signing set up (AGENTS.md,
"Signing"):

```bash
BOAR_VERSION_NAME=<version> scripts/build-offline-apk.sh release
# -> build/boar-offline.apk (Qwen3 1.7B)
BOAR_VERSION_NAME=<version> BOAR_OFFLINE_MODEL=qwen3-4b-instruct-2507-q4km scripts/build-offline-apk.sh release
# -> build/boar-offline-qwen3-4b-instruct-2507-q4km.apk
```

- `BOAR_OFFLINE_MODEL` picks the answer model by its catalog id. The default is Qwen3 1.7B, which keeps the APK under
  2 GiB.
- The script reads each bundled file's SHA-256 and size from `catalog.json` (or a plugin's `bundledAssets`) and stops
  if a file doesn't match.
- The files it bundles go in `build/offline-bundle/`. The script's header lists where each comes from.
- Files over 1 GiB are stored as pieces, and the app joins them on first launch.
- The script warns when the APK reaches 2 GiB.

## Check, name, hash

```bash
scripts/check-release-apk.sh build/boar-offline.apk     # signer, application id, versionCode
cp build/boar-offline.apk boar-v<version>-offline-arm64.apk
sha256sum boar-v<version>-offline-arm64.apk > boar-v<version>-offline-arm64.apk.sha256
```

## Where it can go

- **GitHub releases take files up to 2 GiB.** The 1.7B offline APK fits.
- **The 4B offline APK is over 2 GiB**, so it goes to Hugging Face only (`docs/RELEASING.md` lists where the published
  ones are).
- Publish the `.sha256` next to each APK.

## Try it on a phone

1. Put the phone in airplane mode before you install.
2. Install the APK, open it, and let it unpack. This happens once and takes a minute or two.
3. Setup should finish with no download.
4. Ask a question: the answer should come back with sources.

Write down the phone, the version and how long unpacking took. Restore any setting you changed.

## Limits

- The offline APK installs over the normal one only if it's signed with the same key. Uninstalling first deletes the
  downloaded models.
- It carries one answer model. Others still need a download.
