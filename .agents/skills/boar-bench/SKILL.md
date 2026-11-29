---
name: boar-bench
description: Evaluate a model on a connected Android phone with BOAR's adb runner (BenchActivity), with the built-in questions, a preset, or your own question set, and read the results. Use when asked to benchmark, compare models, time answers on a phone, or answer an outside benchmark's questions with the app.
---

# Benchmarking on a phone

The full reference is AGENTS.md, "Benchmarking models on a connected phone", with the question set in
`docs/EVAL_QUERIES.md` and the method in `docs/DEVICE_EVALUATION.md`. The runner is `BenchActivity`: it works on release
builds, and only adb can start it.

## Before you start

- `adb devices` shows exactly one device, in state `device` (or pass `-s <serial>` to every command).
- **The phone isn't busy.** Starting the runner brings BOAR to the front. Never run it, reinstall, force-stop or
  uninstall while a model is downloading. The phone's owner may be using it: ask first.
- **Keep the screen on and unlocked.** On a lock screen BOAR runs in the background and slows almost to a stop.
  - Check `adb shell settings get global stay_on_while_plugged_in`. If you set it to 3 for the run, put the old value
    back after.
  - Or send `adb shell input keyevent KEYCODE_WAKEUP` every 30 seconds.
- Write down the phone, the build (About), battery and temperature (`adb shell dumpsys battery`) at the start and
  the end.

## Run

```bash
req=$(printf '%s' '{"requestId":"req-1","models":["qwen3-1.7b"],"queries":["greeting-1"]}' | base64 -w0)
adb shell am start -n team.sopa.aoair/team.sopa.boar.bench.BenchActivity --es run eval --es request64 "$req"
adb logcat | grep -i eval                       # progress
```

- `models` matches part of an installed model's id or label. If none matches, the status file lists what is
  installed.
- `"queries":["greeting-1"]` is the quick probe for a new model: does it load, and what prompt format does it get.
  Leave `queries` out for the full fixed set.
- **Your own questions**, for example an outside benchmark: send
  `"pipeline":"legacy","evalSetVersion":"<name>","questions":[{"id":…,"query":…,"category":…}, …]`. They run in place
  of the built-in set, sent exactly as written.
- `"style"`: an answer style id (`succinct`, `detailed`, `personal`). It's checked against the app's styles. Leave it
  out for the default style.
- `"labs":[ids]`: only those plugins answer and check. `"staged"` in the list asks for staged answers. Leave it out
  for none.
- `"retrieval"`: `balanced` (the default), `keyword` or `meaning`.
- Presets (a level and a topic): `scripts/bench-preset.sh fast-plugins`.
- For a debug build use `team.sopa.aoair.native`, and for a Labs build `team.sopa.aoair.labs`, in both the component
  and the paths below.

## Follow it and collect the results

```bash
adb shell cat /sdcard/Android/data/team.sopa.aoair/files/eval-out/requests/<requestId>.status.json
mkdir -p eval-results && adb pull /sdcard/Android/data/team.sopa.aoair/files/eval-out eval-results/
node scripts/eval-summary.mjs --report eval-results/eval-out/<runId>.jsonl
```

- The status file has `state` (`accepted`, `running`, `done`, `failed`), `completed` of `total`, and the current
  question. Poll it instead of the log, which rolls over.
- `<runId>.jsonl` is the source of truth: one row per answer, with `outcome`, `answer`, `ttftMs`, `totalLatencyMs`,
  `tokPerSec`, `retrievedTitles` and `peakRssBytes`.
- `scripts/eval-summary.mjs` needs only Node.

## Report honestly

- Report only what the phone measured. A model that fails to load is a failure, not a skip.
- **Speed swings.** On some phones CPU speed changed up to 5× between sessions, for reasons not yet known. Run at least
  twice, at different times, and report the spread. A run that alternates fast and slow stretches gives answers you can
  score but times you shouldn't quote.
- Say what differs from any run you compare against: the model, the style, the packs installed, the build, the phone.
