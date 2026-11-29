# Evaluation runs

Raw results of BOAR's own evaluation, measured on phones with the 2.x app. Each folder has the
`.jsonl` the phone wrote (one row per answer, the source of truth), and a `.report.md` and
`.answers.md` made from it. Results are also on <https://boarapp.com/docs/results/>.

| Date | App | Phone | Models | Style | Questions | Folder |
|---|---|---|---|---|---|---|
| 2026-11-14 | 2.0.0-rc3-dev-all51 | F3 | Qwen3-1.7B, Qwen3-4B-Instruct-2507 | Succinct | 14 | [2026-11-14-f3-qwen3-1.7b-4b](2026-11-14-f3-qwen3-1.7b-4b/) (`eval-2026-11-14T07-03-23-420Z`) |
| 2026-11-14 | 2.0.0-rc3-dev-all51 | F3 | Qwen3-1.7B, Qwen3-4B-Instruct-2507 | Detailed | 14 | [2026-11-14-f3-qwen3-1.7b-4b](2026-11-14-f3-qwen3-1.7b-4b/) (`eval-2026-11-14T07-13-05-430Z`) |
| 2026-11-14 | 2.0.0-rc3-dev-all53 | F3 | Qwen3-1.7B, Qwen3-4B-Instruct-2507 | Detailed | 47 (30 PT, 17 EN), before the language fix | [2026-11-14-f3-qwen3-1.7b-4b](2026-11-14-f3-qwen3-1.7b-4b/) (`eval-2026-11-14T08-46-27-757Z`) |
| 2026-11-14 | 2.0.0-rc3-dev-all59 | F3 | Qwen3-1.7B | Detailed | 47, after the language fix | [2026-11-14-f3-language-fix](2026-11-14-f3-language-fix/) (`eval-2026-11-14T18-49-49-339Z`) |
| 2026-11-14 | 2.0.0-rc3-dev-all59 | F3 | Qwen3-4B-Instruct-2507 | Detailed | 47, after the language fix | [2026-11-14-f3-language-fix](2026-11-14-f3-language-fix/) (`eval-2026-11-14T19-37-39-131Z`) |
| 2026-11-15 | 2.0.0-rc3-dev-all61 | F3 | Qwen3-0.6B | Succinct and Detailed | 52 | [2026-11-15-f3-qwen3-0.6b-vs-1.7b](2026-11-15-f3-qwen3-0.6b-vs-1.7b/) (`eval-2026-11-15T04-10-07-216Z`, with its scorecard) |
| 2026-11-15 | 2.0.0-rc3-dev-all61 | F3 | Qwen3-1.7B | Succinct and Detailed | 52 | [2026-11-15-f3-qwen3-0.6b-vs-1.7b](2026-11-15-f3-qwen3-0.6b-vs-1.7b/) (`eval-2026-11-15T04-29-11-356Z`, with its scorecard) |
| 2026-11-27 | 2.1.0 | X6, run by adam | Llama 3.2 3B Instruct, Nemotron 3.5 Bolt E4B | Succinct and Detailed | the fixed 17 | [2026-11-27-x6-llama-nemotron-qwen](2026-11-27-x6-llama-nemotron-qwen/) (`eval-2026-11-27T23-03-46-893Z`) |
| 2026-11-28 | 2.1.0 | X6, run by adam | Qwen3-4B-Instruct-2507 | Detailed | the fixed 17 | [2026-11-27-x6-llama-nemotron-qwen](2026-11-27-x6-llama-nemotron-qwen/) (`eval-2026-11-28T00-16-46-988Z`) |
| 2026-11-28 | 2.1.0-native+exp, a Labs test build | F3 and X6 | Qwen3-1.7B, Qwen3-0.6B, LFM2.5-230M, on LiteRT-LM and llama.cpp | none | speed, 5 follow-up inputs, 22 tool questions; CSVs, not `.jsonl` | [2026-11-28-litert-f3-x6](2026-11-28-litert-f3-x6/) |

Phones: **F3** is a POCO F3 (Snapdragon 870, 8 GB, Android 13); **X6** a Xiaomi 2311DRK48G
(MediaTek Dimensity 8300, 12 GB, Android 16). The F3's documents in these runs are test data.
Qwen3-0.6B was tested and is not offered: its health answers were unsafe.

The style is the pass a run asked for. A greeting answers Succinct even in a Detailed pass, so its
row says `personalityId: succinct` with `style: detailed`; reports count it in the Detailed pass.

To make a report again: `node scripts/eval-summary.mjs --report <run>.jsonl` (or `--answers`,
or no flag for a one-line-per-config table).

The 1.x app's runs (September 2026) are at the last commit that has them:
[docs/evidence at 36d1c5fa](https://github.com/rferrari/boar-app/tree/36d1c5fa5b53f51994651d21292a4d07bc65fe7e/docs/evidence).
