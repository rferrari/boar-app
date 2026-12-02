#!/usr/bin/env bash
# Builds libboar_engine.so for this Linux machine into engine/build/desktop-native (outside the Android build).
# usage: engine/desktop/build.sh [out-dir]
# Needs a JDK (JAVA_HOME, for jni.h), cmake 3.22+ and a C++17 compiler; the git submodules (llama.cpp, zstd).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:-$here/../build/desktop-native}"
: "${JAVA_HOME:?set JAVA_HOME to a JDK 17}"
mkdir -p "$out"
cmake -S "$here" -B "$out" -DCMAKE_BUILD_TYPE=Release -DJAVA_HOME="$JAVA_HOME" > "$out.cmake.log" 2>&1 || { cat "$out.cmake.log"; exit 1; }
cmake --build "$out" --target boar_engine -j"$(nproc)"
echo "$out/libboar_engine.so"
