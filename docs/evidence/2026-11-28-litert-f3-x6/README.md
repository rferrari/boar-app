# LiteRT-LM and llama.cpp on two phones (28 November 2026)

Raw data for the article "LiteRT or llama.cpp on a phone? What the GPU changes" on
<https://boarapp.com/articles/>. We ran Google's LiteRT-LM next to BOAR's engine (llama.cpp) on two
phones, ran every test twice on each, and kept only what repeated.

## Setup

**Phones**

| | F3: POCO F3 | X6: Xiaomi 2311DRK48G |
|---|---|---|
| Chip | Snapdragon 870 | Dimensity 8300 |
| GPU | Adreno 650 | Mali |
| Memory Android can use | 7.7 GB | 11.6 GB |
| Android | 13 | 16 |

**Engines**

- llama.cpp as built into BOAR, on the CPU with 4 and 6 threads (8 on the X6 too).
- LiteRT-LM 0.20.0, on the CPU (4, 6 and 8 threads) and on the GPU. The GPU worked on both phones with no
  extra setup. The NPU wasn't tried: we found no LiteRT NPU build for either chip.
- The same BOAR Labs test build on both phones (`2.1.0-native+exp`, not published). LiteRT is not in the
  app you can install.

**Models**

| Model | Engine | Format | Size |
|---|---|---|---|
| Qwen3-1.7B | llama.cpp | GGUF, Q4_K_M | 1.1 GB |
| Qwen3-1.7B | LiteRT | .litertlm, int4 | 977 MB |
| Qwen3-0.6B | LiteRT | .litertlm, int4 | 343 MB |
| LFM2.5-230M | LiteRT | .litertlm, int4 | 178 MB |

Qwen3-1.7B is the same model on both engines, but quantized differently, so the weights are not
bit-identical. LFM2.5-230M is under the LFM Open License v1.0.

## How we measured

1. **Speed.** Each engine's own benchmark: read a 256-token prompt, then write 128 tokens (pp256 /
   tg128). Tokens per second for reading and writing, and the time to the first token.
2. **Two small jobs BOAR needs from a model** (`cases.json`):
   - *Follow-up questions* (`task=topics`, cases t1–t5): after 5 fixed answers, suggest 3 related
     questions for each, 15 slots. A suggestion counts when the app's parser accepts it.
   - *Tool picking* (`task=tools`, cases q1–q22): 22 questions in English and Portuguese, 5 of them need
     no tool. Right tool, and for the 14 questions that take values, right values. The baseline is the
     keyword rules BOAR uses today (`engine=rules`).
3. **Memory.** Free memory (MemAvailable) after loading the helper next to BOAR's chat model
   (`task=load`, in `output`).

Conditions: screen locked, phone charging, airplane mode on. At 38 °C we paused until the phone
cooled; phones stayed between 28 and 42 °C. Qwen3's thinking mode was off for the two jobs.

Two runs **match** when accuracy is identical and times are within about 15%. Where they match we
report the average; where they swing 3× or more, the range. A few rows differ by 16–24% (the F3's
Qwen3-0.6B CPU reading at 4 and 8 threads, and its tool-picking times for the 0.6B and for llama.cpp):
they are marked "no" and still averaged in the Reported column; both runs' values are next to it.

## The two runs per phone

### F3: run A (rounds 1–2) and run B (28 Nov, 22:05–23:00)

Medians; ranges in brackets. Speeds in tokens per second, read / write.

| Test | Run A | Run B | Match? | Reported |
|---|---|---|---|---|
| Qwen3-1.7B, LiteRT GPU, read / write, first token | 230 / 16.0, 1.17 s | 228 (219–230) / 16.3 (15.7–16.3), 1.18 s | yes (<2%) | 229 / 16.1, 1.2 s |
| Qwen3-0.6B, LiteRT GPU | 650 / 34.1, 0.42 s | 646 (605–651) / 32.2 (31.8–32.6), 0.43 s | yes (write −5.6%) | 648 / 33.2, 0.43 s |
| Qwen3-1.7B, LiteRT CPU, 6 threads | 33 (31–33) / 5.0, 7.9 s | 33 (32–38) / 5.1, 7.9 s | yes | 33 / 5.0, 7.9 s |
| Qwen3-0.6B, LiteRT CPU, 6 threads | 56.7 / 6.1 | 58.0 / 6.1 | yes | 57 / 6.1 |
| Qwen3-0.6B, LiteRT CPU, 4 / 8 threads | 47.8 / 5.9 ; 47.2 / 5.9 (1–2 runs) | 57.9 / 6.1 ; 57.3 / 6.1 | no: read +21% (A had 1–2 runs) | 53 / 6.0 ; 52 / 6.0 (average) |
| llama.cpp Qwen3-1.7B, 4 threads | 38.7 / 11.6 (±2.5) | 38.8 / 10.4 (±1.5) | yes | 38.8 / 11.0 |
| llama.cpp Qwen3-1.7B, 6 threads | 53.5 / 10.8 | 54.1 / 10.3 | yes | 53.8 / 10.6 |
| Follow-ups kept of 15: LFM2.5-230M / 0.6B / 1.7B (LiteRT) | 15 / 10 / 5 | 15 / 10 / 5 | identical | 15 / 10 / 5 |
| Follow-ups kept, llama.cpp 1.7B (two task blocks) | 8 and 8 | 8 and 7 | within 1 | 7–8 (A: 7–9 over 5 runs) |
| Follow-ups time: 230M / 0.6B / 1.7B (LiteRT) | 0.56 / 1.80 / 2.28 s | 0.55 / 1.90 / 2.29 s | yes (<6%) | 0.56 / 1.85 / 2.28 s |
| Tools right of 22 (values of 14): rules / llama.cpp / 230M / 0.6B / 1.7B | 12 / 21 (12) / 15 (9) / 19 (5) / 21 (12) | identical | identical | same |
| Tools time: 230M / 0.6B / 1.7B (LiteRT) | 0.41 / 1.56 / 3.06 s | 0.42 / 1.81 / 3.18 s | 230M, 1.7B yes; 0.6B +16% | 0.42 / 1.7 / 3.1 s |
| Tools time, llama.cpp (230M block / 0.6B block) | 1.54 / 1.50 s | 1.72 / 1.86 s | +12% / +24% | 1.6 / 1.7 s |
| Free memory with the chat model: + 230M / + 0.6B | 0.55 and 1.57 / 0.10–0.29 GB | 1.58 / 0.07 GB | 230M within A's spread; 0.6B 0.03 GB below A's range | 230M 0.55–1.58, 0.6B 0.07–0.29 GB |

Run B started its task block at 39 °C (several 50 s pauses at 38–39 °C), with 1.7 GB free at the start
(earlier runs 2.7–3.3 GB); llama.cpp's task times are the most sensitive to that.

### X6: run 1 (Wi-Fi on) and run 5 (offline)

Same speed-first order. Runs 2 and 4 (tasks first) are in `raw-x6/` as extra evidence.

| Test | Run 1 | Run 5 | Match? | Reported |
|---|---|---|---|---|
| Qwen3-0.6B, LiteRT GPU, read / write, first token | 345 / 24.2, 0.78 s | 350 / 24.2, 0.78 s | yes | 348 / 24.2, 0.78 s |
| Qwen3-1.7B, LiteRT GPU | 118 / 12.1, 2.3 s | 121 / 12.5, 2.2 s | yes (+3%) | 119 / 12.3, 2.25 s |
| Qwen3-1.7B, LiteRT CPU, 6 threads | 34 / 5.5, 7.7 s | 36 / 5.8, 7.3 s | yes | 35 / 5.6, 7.5 s |
| Qwen3-0.6B, LiteRT CPU, 6 threads | 57.8 / 6.9 | 57.5 / 7.25 | yes | 57.6 / 7.1 |
| llama.cpp Qwen3-1.7B, 4 threads | 64.5 / 13.5 | 13.2 / 3.4 | no, 5× apart | no average: write 2.9–15.3 over all sessions |
| llama.cpp Qwen3-1.7B, 6 / 8 threads, write | 7.1 / 5.8 | 12.5 / 9.3 | no, +76% / +60% | no average: varied |
| Follow-ups kept of 15: 230M / 0.6B / 1.7B | 13 / 10 / 5 | 13 / 10 / 5 | identical | 13 / 10 / 5 |
| Follow-ups time: 230M / 0.6B / 1.7B | 1.09 / 3.23 / 4.50 s | 1.07 / 3.02 / 6.68 s | 230M, 0.6B yes; 1.7B +48% | 1.08 / 3.1 s; 1.7B 4.5–6.7 s |
| Tools right of 22: 230M / 0.6B / 1.7B | 11 / 19 / 21 | 11 / 19 / 21 | identical | same |
| Tools time: 230M / 0.6B / 1.7B (LiteRT) | 0.73 / 3.27 / 5.52 s | 0.73 / 3.01 / 7.70 s | 230M, 0.6B yes; 1.7B +40% | 0.73 / 3.1 s; 1.7B 5.5–7.7 s |
| llama.cpp 1.7B task time: follow-ups / tools | 2.0 / 1.9–2.2 s | 1.8 / 1.7 s | yes | 1.9 / 1.9 s |
| Free memory with the chat model: + 230M / + 0.6B | 2.9–3.6 / 1.6–2.5 GB | 4.3 / 2.8 GB | no: run 5 left 0.3–0.7 GB more than run 1's range | 230M 2.9–4.3, 0.6B 1.6–2.8 GB |

Run 5 (23:35–00:20): offline (airplane mode on, Wi-Fi off), 34.1 → 37.6 °C with pauses at 38 °C,
5.4 GB free at the start. Runs 2 (offline) and 4 (Wi-Fi on) showed the same kind of llama.cpp swing, so
the slowdown doesn't need Wi-Fi off; that doesn't rule out the network playing some part. On the X6, llama.cpp and LiteRT on the CPU swung up to 5× between
sessions; LiteRT on the GPU stayed steady. The cause is still unknown.

## Files

- `raw-f3/`: F3 run A, one CSV per run or block (`f3-speed-*`, `f3-t*-r*`, `f3-gpu-r*`: speed;
  `f3r2-*`: tasks, round 2 with the fixed parser).
- `raw-f3-run2/`: F3 run B (`f3run2-*`), next to a copy of run A's files.
- `raw-x6/`: X6 runs 1 (`x6-*`), 2 (`run2-*`), 3 (`run3-*`, llama.cpp only), 4 (`run4-*`) and 5 (`run5-*`).
- `all-runs.csv`: the F3 run A rows in one file, with a `file` column.
- `cases.json`: the 22 tool questions and the 5 follow-up inputs, with their ids.
- `final-inputs/prompts.json`: 8 long prompts prepared for the next test (long prompts and real chats);
  not used in these runs.

CSV columns: `task` (`speed`, `load`, `topics`, `tools`), `engine` (`litert`, `llama.cpp`, `rules`),
`model`, `backend` (`cpu`, `gpu`), `device`, `build`, `case`, `time_ms`, `result`, `right_tool`,
`right_args`, `output`.

## llama.cpp speed, per session

The llama.cpp speed runs used llama-bench through BOAR's BenchActivity, whose results were logged, not
written to the CSVs. These are the logged values (Qwen3-1.7B, pp256 / tg128, tokens per second, read /
write):

| Session | 4 threads | 6 threads | 8 threads |
|---|---|---|---|
| F3 run A | 38.7 / 11.6 (±2.5) | 53.5 / 10.8 | |
| F3 run B | 38.8 / 10.4 (±1.5) | 54.1 / 10.3 | |
| X6 run 1 (15:15, Wi-Fi on) | 64.5 / 13.5 | 51.7 / 7.1 (±4.6) | 46.0 / 5.8 |
| X6 run 2 (offline) | 13.2 / 3.3 | 11.6 / 1.7 | 14.4 / 1.8 |
| X6 after Wi-Fi on and clearing background apps | 45.4 / 9.8, then 76.0 / 15.3 and 72.2 / 15.1 | | |
| X6 run 4 (Wi-Fi on) | 12.2 / 2.9 | 42.8 (±27) / 10.5 | 51.4 / 7.0 |
| X6 run 5 (offline) | 13.2 / 3.4 | 56.9 / 12.5 | 57.5 / 9.3 |

The X6's 4-thread bench was slow in 3 of the 5 sessions, whatever the network state. Ruled out as the
cause: heat (slow sessions ran at 33–38 °C, a fast one up to 42 °C), free memory (5–6 GB in every slow
session), Wi-Fi alone (slow sessions happened with it on and off), pinning to the big cores, and test order. The F3 had one slow phase right after the
first install (1.2–1.7 tokens per second) that never came back.

## Limits

Two phones, two runs each: not a ranking of chips. Follow-up quality was judged by one reader on 5
cases. The tool parser is strict: LFM2.5-230M gave two right "no tool" answers that were scored wrong
because it added text after them. Test build, not release. NPU not tried. Long prompts not tested.
