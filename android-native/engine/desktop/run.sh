#!/usr/bin/env bash
# Answers a question set on this computer through BOAR's answer path (DesktopRunner in engine/src/test).
# usage: engine/desktop/run.sh <request.json | topic.json> <out-dir> [limit]
# Needs JAVA_HOME (a JDK 17). Packs: BOAR_DESKTOP_PACKS (colon-separated .sqlite files, opened read-only); the other
# settings are environment variables too (docs/DESKTOP_RUNNER.md). Builds the native library first (incrementally).
set -euo pipefail
[ $# -ge 2 ] || { echo "usage: $0 <request.json | topic.json> <out-dir> [limit]" >&2; exit 2; }
here="$(cd "$(dirname "$0")" && pwd)"
engine="$(cd "$here/.." && pwd)"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17}"; export JAVA_HOME
questions="$(realpath "$1")"; out="$(realpath -m "$2")"; mkdir -p "$out"
lib="$engine/build/desktop-native"
# Built every time: CMake rebuilds only what changed, so the library always matches this checkout.
"$here/build.sh" "$lib" > /dev/null
export BOAR_DESKTOP_LIB_DIR="$lib" BOAR_DESKTOP_QUESTIONS="$questions" BOAR_DESKTOP_OUT="$out"
if [ -n "${3:-}" ]; then export BOAR_DESKTOP_LIMIT="$3"; fi
cd "$engine/.."
./gradlew -q :engine:testDebugUnitTest --rerun --tests '*DesktopRunner*'
