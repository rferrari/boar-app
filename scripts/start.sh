#!/usr/bin/env bash
# `make start`: a numbered menu of BOAR's build, phone, emulator, bench and check commands (adam, 1 Dec 2026: "a make
# start that prompts choices ... we have a bunch of scripts I don't know how to use"). Each entry is also a subcommand,
# which is what the Makefile's plain targets call:
#
#   scripts/start.sh               # the menu; picks run, then it comes back
#   scripts/start.sh install       # one action, no menu (APK=..., SERIAL=..., PKG=..., AVD=... as variables)
#
# Nothing here uninstalls, wipes app data or pushes to git. The release build reads the signing key named in
# ~/.gradle/gradle.properties (never in the repo); nothing here changes it. Phone names come from the optional
# scripts/phones.local.json ({"<serial>": "X6", ...}, gitignored).
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
AN="$ROOT/android-native"
PHONES="$ROOT/scripts/phones.local.json"
APK_DIR="$AN/app/build/outputs/apk"

say()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\033[31m%s\033[0m\n' "$*" >&2; return 1; }
have() { command -v "$1" >/dev/null 2>&1; }

gradle() { (cd "$AN" && ./gradlew "$@"); local rc=$?; (cd "$AN" && ./gradlew --stop -q) ; return $rc; }

phone_name() {  # serial -> name from phones.local.json, or the model adb reports
    local s="$1" n=""
    [[ -f "$PHONES" ]] && have node && n=$(node -e 'const p=require(process.argv[1]);process.stdout.write(p[process.argv[2]]||"")' "$PHONES" "$s" 2>/dev/null)
    [[ -n "$n" ]] || n=$(adb -s "$s" shell getprop ro.product.model </dev/null 2>/dev/null | tr -d '\r')
    echo "${n:-?}"
}

devices() {  # serials in state "device"
    adb devices 2>/dev/null | awk 'NR>1 && $2=="device" {print $1}'
}

pick_device() {  # sets SERIAL: the one device, or asks
    [[ -n "${SERIAL:-}" ]] && return 0
    local list=($(devices))
    case ${#list[@]} in
        0) fail "No device. Plug a phone in with USB debugging on, or start the emulator."; return 1 ;;
        1) SERIAL=${list[0]} ;;
        *) say "Which device?"
           local labels=() s
           for s in "${list[@]}"; do labels+=("$s ($(phone_name "$s"))"); done
           select l in "${labels[@]}"; do [[ -n "$l" ]] && SERIAL=${l%% *} && break; done ;;
    esac
    echo "Device: $SERIAL ($(phone_name "$SERIAL"))"
}

pkg_of_apk() {  # the APK's application id (aapt2 when the SDK has it; Labs and release share the release folder)
    local aapt; aapt=$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/*/aapt2 2>/dev/null | tail -1)
    if [[ -x "$aapt" ]]; then "$aapt" dump badging "$1" 2>/dev/null | sed -n "s/^package: name='\([^']*\)'.*/\1/p" | head -1; return; fi
    case "$1" in
        */debug/*) echo team.sopa.boar.debug ;;
        */devtest/*) echo team.sopa.boar.devtest ;;
        *) echo "${PKG:-team.sopa.boar}" ;;
    esac
}

last_apk() { ls -t "$APK_DIR"/*/*.apk 2>/dev/null | head -1; }

pick_pkg() {  # sets PKG: release, debug or Labs id
    [[ -n "${PKG:-}" ]] && return 0
    say "Which BOAR?"
    select p in team.sopa.boar "team.sopa.boar.debug (debug)" "team.sopa.boar.labs (Labs)"; do
        [[ -n "$p" ]] && PKG=${p%% *} && break
    done
}

# ---- USB offline setup ------------------------------------------------------------------------------------------
usb-setup() { say "BOAR offline over USB: pick models and packs here, they go to the phone; the phone never needs the internet"
              have node || { fail "Node isn't installed (it runs scripts/usb-setup.mjs)."; return 1; }
              node "$ROOT/scripts/usb-setup.mjs" ${SERIAL:+--serial "$SERIAL"} ${PKG:+--package "$PKG"}; }

# ---- Build -------------------------------------------------------------------------------------------------------
build-release() { say "BOAR release APK, as published: Plugins in Settings, released labs only (signed with the key in ~/.gradle/gradle.properties, else debug-signed)"
                  gradle assembleRelease -Pboar.experimentalFeatures=true && ls -l "$APK_DIR"/release/*.apk; }
build-debug()   { say "Debug APK (team.sopa.boar.debug, installs beside the release BOAR)"
                  gradle assembleDebug && ls -l "$APK_DIR"/debug/*.apk; }
build-labs()    { say "Labs APK (team.sopa.boar.labs, every lab, installs beside BOAR with its own data)"
                  gradle assembleRelease -Pboar.experimentalFeatures=true -Pboar.appIdSuffix=.labs -Pboar.labs.released=false \
                      && ls -l "$APK_DIR"/release/*.apk; }
pack-test()     { say "Knowledge pack, quick pipeline check (200 articles, id test-pack)"
                  npm --prefix "$ROOT/scripts" install --silent && (cd "$ROOT" && npm --prefix scripts run pack:build -- --limit 200 --id test-pack); }
pack-full()     { say "Knowledge pack, full Vital Articles level 5 (hours; resumes from build/knowledge-pack/)"
                  npm --prefix "$ROOT/scripts" install --silent && (cd "$ROOT" && npm --prefix scripts run pack:build); }

pack-push()     { local f="${PACK:-}"
                  [[ -n "$f" ]] || { local packs=($(ls -t "$ROOT"/build/knowledge-pack/*.sqlite 2>/dev/null))
                      [[ ${#packs[@]} -gt 0 ]] || { fail "No pack in build/knowledge-pack/. Build one first."; return 1; }
                      say "Which pack?"; select f in "${packs[@]}"; do [[ -n "$f" ]] && break; done; }
                  pick_device || return 1; pick_pkg
                  say "Copying $(basename "$f") to $PKG on $SERIAL (needs a debuggable build: debug or Labs)"
                  (cd "$ROOT" && npm --prefix scripts run pack:push -- "$f" --package "$PKG" --serial "$SERIAL"); }

# ---- Phone (USB) -------------------------------------------------------------------------------------------------
list-devices() { say "Devices"; local s; for s in $(devices); do echo "$s  $(phone_name "$s")"; done
                 adb devices | awk 'NR>1 && NF && $2!="device" {print $1"  ("$2")"}'; }
install() {
    local apk="${APK:-$(last_apk)}"
    [[ -f "$apk" ]] || { fail "No APK. Build one first (make build-debug / build-release)."; return 1; }
    pick_device || return 1
    say "Installing $(basename "$apk") ($(pkg_of_apk "$apk")) on $SERIAL, keeping its data (adb install -r)"
    echo "Don't do this while BOAR is downloading a model on that phone. The phone may ask you to tap Allow."
    local out rc; out=$(adb -s "$SERIAL" install -r "$apk" 2>&1); rc=$?; echo "$out"
    if grep -q INSTALL_FAILED_UPDATE_INCOMPATIBLE <<<"$out"; then
        echo "Signed with another key than the installed BOAR. Uninstalling would delete its models and chats, so this"
        echo "menu won't do it. Build with the right key, or install the debug or Labs build beside it."
        return 1
    fi
    return $rc
}
mirror()  { have scrcpy || { fail "scrcpy isn't installed (dnf install scrcpy)."; return 1; }; pick_device && scrcpy -s "$SERIAL"; }
logcat()  { pick_device || return 1; pick_pkg; say "BOAR's log on $SERIAL (Ctrl-C to stop)"
            local pid; pid=$(adb -s "$SERIAL"  shell pidof "$PKG" </dev/null | tr -d '\r')
            [[ -n "$pid" ]] || { fail "$PKG isn't running. Open it on the phone first."; return 1; }
            adb -s "$SERIAL" logcat --pid="$pid"; }
pull-eval() { pick_device || return 1; pick_pkg; local out="$ROOT/eval-results/$(date +%y%m%d-%H%M)-$SERIAL"
              say "Copying $PKG's eval-out to $out"; mkdir -p "$out"
              adb -s "$SERIAL" pull "/sdcard/Android/data/$PKG/files/eval-out" "$out/" && ls "$out"/eval-out | tail -5; }

# ---- Emulator ----------------------------------------------------------------------------------------------------
emu() { local e="${ANDROID_HOME:-$HOME/Android/Sdk}/emulator/emulator"; [[ -x "$e" ]] || e=emulator; echo "$e"; }
list-avds() { say "Emulators (AVDs)"; "$(emu)" -list-avds; }
start-emulator() {
    local avd="${AVD:-}"
    if [[ -z "$avd" ]]; then
        local avds=($("$(emu)" -list-avds)); [[ ${#avds[@]} -gt 0 ]] || { fail "No AVD. Make one in Android Studio's Device Manager."; return 1; }
        if [[ ${#avds[@]} -eq 1 ]]; then avd=${avds[0]}; else say "Which emulator?"; select avd in "${avds[@]}"; do [[ -n "$avd" ]] && break; done; fi
    fi
    say "Starting $avd (in the background; log in /tmp/boar-emulator-$avd.log)"
    nohup "$(emu)" -avd "$avd" >"/tmp/boar-emulator-$avd.log" 2>&1 &
    adb wait-for-device && echo "Booting; wait for the home screen."
}
install-emulator() {
    local emus=($(devices | grep '^emulator-'))
    [[ ${#emus[@]} -gt 0 ]] || { fail "No emulator running. Start one first (make start-emulator)."; return 1; }
    local apk="${APK:-$(ls -t "$APK_DIR"/debug/*.apk 2>/dev/null | head -1)}"
    [[ -f "$apk" ]] || { fail "No debug APK. Build one first (make build-debug)."; return 1; }
    SERIAL=${SERIAL:-${emus[0]}} APK="$apk" install
}

# ---- Bench -------------------------------------------------------------------------------------------------------
bench-preset() {
    local preset="${PRESET:-}"
    if [[ -z "$preset" ]]; then say "Which preset? (the phone must be idle: this brings BOAR to the front)"
        select preset in fast fast-plugins medium medium-research complete complete-research; do [[ -n "$preset" ]] && break; done; fi
    pick_device || return 1; pick_pkg
    ANDROID_SERIAL="$SERIAL" "$ROOT/scripts/bench-preset.sh" "$preset" --package "$PKG"
}
eval-summary() { local r=("${REPORT:-}"); [[ -n "${r[0]}" ]] || { read -rp "Results .jsonl (path or glob): " g; r=($g); }
                 node "$ROOT/scripts/eval-summary.mjs" --report "${r[@]}"; }
dashboard() { say "Evaluation dashboard (~/Desktop/boar-evals/index.html; copies new runs off every phone on adb first)"
              node "$ROOT/scripts/eval-dashboard.mjs" --pull; }
desktop-runner() {
    local d="$AN/engine/desktop"
    [[ -x "$d/run.sh" ]] || { fail "The desktop runner isn't on this branch (it lives on measure/desktop-runner)."; return 1; }
    local req="${REQUEST:-}" out="${OUT:-}"
    [[ -n "$req" ]] || read -rp "Request JSON: " req
    [[ -n "$out" ]] || read -rp "Output folder: " out
    say "Desktop runner (CPU unless BOAR_DESKTOP_SERVER points at a llama-server; see engine/desktop/)"
    (cd "$AN" && "$d/run.sh" "$req" "$out"); local rc=$?; (cd "$AN" && ./gradlew --stop -q); return $rc
}

# ---- Checks ------------------------------------------------------------------------------------------------------
unit-test()     { say "Engine unit tests (no device)"; gradle :engine:testDebugUnitTest; }
compile()       { say "The app compiles (experimental on)"; gradle :app:compileDebugKotlin -Pboar.experimentalFeatures=true; }
check-release() { local apk="${APK:-$(ls -t "$APK_DIR"/release/*.apk 2>/dev/null | head -1)}"
                  [[ -f "$apk" ]] || { fail "No release APK. Build one first."; return 1; }
                  say "Release checks on $(basename "$apk"): id, versionCode, release signer"; "$ROOT/scripts/check-release-apk.sh" "$apk"; }
offline-proof() { local apk="${APK:-$(last_apk)}"; [[ -f "$apk" ]] || { fail "No APK. Build one first."; return 1; }
                  say "Network audit of $(basename "$apk")"; "$ROOT/scripts/offline-proof.sh" "$apk"; }
engine-updates() { say "New commits from llama.cpp, zstd and the labs' engines (reads only)"; "$ROOT/scripts/engine-updates.sh"; }

# ---- Menu --------------------------------------------------------------------------------------------------------
# "action|label" runs an action; ">NAME|label" opens the submenu NAME.
MENU=(
    "usb-setup|Set up a phone offline over USB (models and packs from this computer)"
    ">BUILD|Build ▸"
    ">CHECK|Check ▸"
    ">PACKS|Knowledge packs ▸"
    "list-devices|Phone: list devices with their names"
    "install|Phone: install the last built APK, keeping data"
    "mirror|Phone: mirror the screen (scrcpy)"
    "logcat|Phone: BOAR's log"
    "pull-eval|Phone: copy evaluation results to eval-results/"
    "list-avds|Emulator: list emulators"
    "start-emulator|Emulator: start one"
    "install-emulator|Emulator: install the debug APK on it"
    ">BENCH|Benchmark ▸"
)
BUILD=(
    "build-release|BOAR release APK (team.sopa.boar), as published"
    "build-debug|Debug APK (team.sopa.boar.debug, beside the release)"
    "build-labs|BOAR Labs APK (team.sopa.boar.labs, separate app, every lab)"
)
CHECK=(
    "unit-test|Engine unit tests"
    "compile|The app compiles"
    "check-release|Release APK (id, versionCode, signer)"
    "offline-proof|An APK's network audit"
    "engine-updates|New upstream engine commits"
)
PACKS=(
    "pack-test|Build a 200-article test pack (quick pipeline check)"
    "pack-full|Build the full Vital Articles pack (hours, resumes)"
    "pack-push|Copy a built pack to a phone (debug or Labs build)"
)
BENCH=(
    "bench-preset|Run a preset on a phone and print the scorecard"
    "eval-summary|Summarize a results .jsonl"
    "dashboard|Rebuild the evaluation dashboard"
    "desktop-runner|Answer a question set on this computer"
)

menu() {  # menu TITLE ARRAY-NAME; q quits the top menu, b goes back from a submenu
    local title="$1" back="q to quit"; local -n items="$2"
    [[ "$2" != MENU ]] && back="b back, q quit"
    while true; do
        say "$title ($back)"
        local i=1 e
        for e in "${items[@]}"; do printf '%3d) %s\n' $i "${e#*|}"; i=$((i+1)); done
        local pick; read -rp "> " pick || return 1
        case "$pick" in
            q|quit) return 1 ;;
            b|back) [[ "$2" != MENU ]] && return 0 ;;
        esac
        if [[ "$pick" =~ ^[0-9]+$ ]] && (( pick >= 1 && pick <= ${#items[@]} )); then
            local e=${items[$((pick-1))]} cmd=${items[$((pick-1))]%%|*}
            if [[ "$cmd" == ">"* ]]; then local t=${e#*|}; menu "${t% ▸}" "${cmd#>}" || return 1
            else ( SERIAL="" PKG=""; "$cmd" ) || echo "(that step failed; back to the menu)"; fi
        elif [[ "$pick" != b && "$pick" != back ]]; then
            echo "Pick a number from 1 to ${#items[@]}, or ${back% *}."
        fi
    done
}

help() {  # every action as a make target, by group
    local g e
    for g in BUILD CHECK PACKS MAIN BENCH; do
        local -n arr=$g 2>/dev/null; [[ $g == MAIN ]] && local -n arr=MENU
        printf '\n%s\n' "$(case $g in BUILD) echo Build;; CHECK) echo Check;; PACKS) echo "Knowledge packs";; MAIN) echo "Phone and emulator";; BENCH) echo Benchmark;; esac)"
        for e in "${arr[@]}"; do [[ "$e" == ">"* ]] && continue; local t=${e%%|*}; [[ $t == unit-test ]] && t=test
            printf '  make %-18s %s\n' "$t" "${e#*|}"; done
        unset -n arr
    done
}

ACTIONS=("${BUILD[@]%%|*}" "${CHECK[@]%%|*}" "${PACKS[@]%%|*}" "${BENCH[@]%%|*}")
for e in "${MENU[@]}"; do [[ "$e" == ">"* ]] || ACTIONS+=("${e%%|*}"); done

if [[ $# -eq 0 ]]; then menu "BOAR: make start" MENU; exit 0
elif declare -F "$1" >/dev/null && [[ "$1" != menu ]]; then "$@"
else echo "Unknown action: $1. Actions: ${ACTIONS[*]}" >&2; exit 2
fi
