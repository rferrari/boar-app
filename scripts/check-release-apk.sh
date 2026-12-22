#!/usr/bin/env bash
# Checks a release APK before it is uploaded to a GitHub Release. Exit 1 unless:
# - the application id is BOAR's (team.sopa.boar, or team.sopa.boar.offline for the offline variant),
# - versionCode equals the one in android-native/app/build.gradle.kts (an APK with the same or a lower code
#   won't install over the previous release),
# - the APK is signed with v1.0.0's key: a different signer can't update an installed BOAR,
# - every lab in android-native/app/src/labs/released.txt that names its executables (engines= in its plugin.properties)
#   has them in the APK: they are gitignored, so a build from a fresh checkout leaves them out without a word (2.3.0
#   shipped Designer without its drawing engine). RELEASE_SKIP_ENGINES=1 turns that check into a warning, for a build
#   that is not going to be published (the Release APK workflow without a tag: it doesn't build the engines).
#
#   scripts/check-release-apk.sh dist/boar-downloader-1.1.0-arm64.apk
#   RELEASE_VARIANT=offline scripts/check-release-apk.sh dist/boar-offline-1.1.0-arm64.apk
#
# Needs the Android SDK build-tools (aapt2, apksigner) and a Java runtime for apksigner.
set -euo pipefail

apk=${1:?usage: $0 <release.apk>}
variant=${RELEASE_VARIANT:-downloader}
[[ -f "$apk" ]] || { echo "not found: $apk" >&2; exit 2; }
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# Signer certificate SHA-256 of v1.0.0 (apksigner verify --print-certs on boar-v1.0.0-arm64.apk,
# CN=BOAR, O=sopa.team); the same key the results server pins as RELEASE_CERT.
# A fork checks its own key: RELEASE_SIGNER=<its certificate SHA-256> scripts/check-release-apk.sh <apk>
RELEASE_SIGNER=${RELEASE_SIGNER:-7cf514f9ab8253cbd78eb7d112d66fd05c2ad27e6fc987bf8f3276a7eedf1f01}

case "$variant" in
  downloader) want_package=team.sopa.boar ;;
  offline) want_package=team.sopa.boar.offline ;;
  *) echo "RELEASE_VARIANT must be downloader or offline" >&2; exit 2 ;;
esac
want_code=$(sed -n 's/^[[:space:]]*versionCode[[:space:]]*=[[:space:]]*\([0-9][0-9]*\).*/\1/p' "$ROOT/android-native/app/build.gradle.kts" | head -1)
[[ -n "$want_code" ]] || { echo "android-native/app/build.gradle.kts has no versionCode = N" >&2; exit 2; }

sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
tools=$(ls -d "$sdk"/build-tools/* 2>/dev/null | sort -V | tail -1 || true)
[[ -x "$tools/aapt2" && -x "$tools/apksigner" ]] || { echo "aapt2/apksigner not found under $sdk/build-tools" >&2; exit 2; }

fail=0
bad() { echo "FAIL: $*" >&2; fail=1; }

badging=$("$tools/aapt2" dump badging "$apk" | awk 'NR==1')
package=$(sed -n "s/.*package: name='\([^']*\)'.*/\1/p" <<<"$badging")
code=$(sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" <<<"$badging")
name=$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<<"$badging")
[[ "$package" == "$want_package" ]] || bad "package is '$package', expected '$want_package'"
[[ "$code" == "$want_code" ]] || bad "versionCode is '$code', build.gradle.kts says '$want_code'"

signers=$("$tools/apksigner" verify --print-certs "$apk" 2>&1) || bad "apksigner verify failed: $signers"
signer=$(grep -m1 "certificate SHA-256 digest" <<<"$signers" | awk '{print $NF}' || true)
[[ "$signer" == "$RELEASE_SIGNER" ]] || bad "signer is '${signer:-none}', expected v1.0.0's $RELEASE_SIGNER"

# The released labs' engines (skipped for the offline variant's own checks only if it has no labs list).
released="$ROOT/android-native/app/src/labs/released.txt"
if [[ -f "$released" ]]; then
  engine_bad() { if [[ "${RELEASE_SKIP_ENGINES:-}" == 1 ]]; then echo "WARN: $* (RELEASE_SKIP_ENGINES=1: not for a release)" >&2; else bad "$*"; fi; }
  libs=$(unzip -Z1 "$apk" 'lib/arm64-v8a/*' 2>/dev/null || true)
  # Read as Gradle reads it: a # starts a comment, each line and its id are trimmed (PR 207 review).
  for id in $(sed -e 's/#.*//' -e 's/^[[:space:]]*//' "$released" | sed -n 's/^\([A-Za-z0-9_]*\)[[:space:]]*:.*/\1/p'); do
    for props in "$ROOT"/android-native/app/src/labs/plugins/*/plugin.properties; do
      # A folder whose name starts with _ is parked: the build skips it (docs/PLUGINS.md).
      [[ "$(basename "$(dirname "$props")")" == _* ]] && continue
      # Spaces around = are allowed, as in Java properties.
      grep -Eq "^[[:space:]]*id[[:space:]]*=[[:space:]]*$id[[:space:]]*\$" "$props" || continue
      grep -Eq '^[[:space:]]*review[[:space:]]*=[[:space:]]*true[[:space:]]*$' "$props" && continue
      engines=$(sed -n 's/^[[:space:]]*engines[[:space:]]*=[[:space:]]*//p' "$props" | tr ',' ' ')
      for e in $engines; do
        grep -qx "lib/arm64-v8a/$e" <<<"$libs" || engine_bad "lab '$id' is released but its engine $e is not in the APK (build it: AGENTS.md, Boar Labs engines)"
      done
    done
  done
fi

if [[ $fail == 0 ]]; then
  echo "OK: $apk ($package $name, versionCode $code, signed with the release key)"
fi
exit $fail
