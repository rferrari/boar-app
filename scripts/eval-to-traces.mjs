#!/usr/bin/env node
// BOAR's evaluation rows (<runId>.jsonl, one row per answer: the phone's BenchActivity or the desktop runner) ->
// boar-bench EvalTrace v1 lines (protocol 1.0.0), for boar-bench's validator and judge.
//
//   node scripts/eval-to-traces.mjs <rows.jsonl> <questions.public.jsonl> --host "<where it ran>" [--ram-gb 8] > traces.jsonl
//   node harness/validate.mjs traces.jsonl      # then, in boar-bench: its schema check
//
// <questions.public.jsonl> is boar-bench's question set (one {"id", "question", ...} per line); rows whose queryId it
// doesn't have are left out. Only what a row holds is filled in: anything it doesn't record is null or empty, never
// guessed. The adapter is "android-app" and the device an Android phone for both: the desktop runner runs the app's
// answer path with an 8 GB phone's Auto settings, so --ram-gb defaults to 8; --host says where it really ran.
// Needs only Node, no npm install.
import { readFileSync } from "node:fs";

const args = process.argv.slice(2);
const flag = (name) => {
  const i = args.indexOf(name);
  return i >= 0 ? args[i + 1] : undefined;
};
const files = args.filter((a, i) => !a.startsWith("--") && !(i > 0 && args[i - 1].startsWith("--")));
const host = flag("--host");
const ramGb = Number(flag("--ram-gb") ?? 8);
if (files.length !== 2 || !host || !(ramGb > 0)) {
  console.error('usage: node scripts/eval-to-traces.mjs <rows.jsonl> <questions.public.jsonl> --host "<where it ran>" [--ram-gb N]');
  process.exit(1);
}

const lines = (f) => readFileSync(f, "utf8").split("\n").filter((l) => l.trim()).map((l) => JSON.parse(l));
const questions = new Map(lines(files[1]).map((q) => [q.id, q]));
const rows = lines(files[0]).filter((r) => questions.has(r.queryId));

const iso = (ms) => new Date(ms).toISOString();
for (const r of rows) {
  const version = r.appVersion || "unknown";
  const ok = r.outcome === "success";
  const titles = r.retrievedTitles || [];
  const peak = r.peakRssBytes;
  const arm = r.arm || "main";
  const trace = {
    protocol: "1.0.0",
    runId: r.runId,
    itemId: r.queryId,
    question: questions.get(r.queryId).question,
    // A desktop row says whether the checkout had uncommitted changes ("dirty"); a phone's row doesn't, and an
    // installed build is taken as its commit (About shows it).
    engine: { commit: version, arm, dirty: r.dirty === true },
    runtime: { adapter: "android-app", host, model: r.modelId, sampler: {}, versions: { boar: version } },
    config: {
      commit: version.length >= 7 ? version : `${version}-release`,
      arm,
      modelId: r.modelId,
      settings: { style: r.personalityId, stagedAnswers: r.path === "staged", retrievalMode: r.retrievalMode, maxTokens: r.maxTokens, searchArm: r.searchArm ?? null },
      kit: [],
      device: { platform: "android", ramGb },
    },
    route: { task: r.taskType, tier: null, outcome: r.outcome, reasonCodes: r.reasonCodes || [] },
    // The row keeps the titles the answer was given, not the retriever's raw list or what the text cites.
    retrieval: { raw: [], kept: titles.map((t) => ({ title: t, section: null, source: null, similarity: null })), dropped: [] },
    answer: { text: r.answer || "", cited: [], shown: titles, declined: false, weakSources: false, warnings: [] },
    timing: {
      ttftMs: r.ttftMs ?? null, totalMs: r.totalLatencyMs ?? null, retrievalMs: r.retrievalMs ?? null, prefillMs: r.promptMs ?? null,
      decodeTokPerSec: r.tokPerSec ?? null, promptTokens: r.promptTokens ?? null, outputTokens: r.predictedTokens ?? null,
    },
    resources: { peakRssMb: typeof peak === "number" ? peak / 1048576 : null, thermal: null, sustainedRatio: null },
    events: [],
    error: ok ? null : { code: `app-${r.outcome}`, message: r.errorMessage || "no answer" },
    createdAt: r.createdAt ? iso(r.createdAt) : new Date().toISOString(),
  };
  console.log(JSON.stringify(trace));
}
