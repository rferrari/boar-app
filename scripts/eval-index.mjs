#!/usr/bin/env node
// One index of evaluation runs, from what each run says about itself (docs/EVAL_QUERIES.md, "How we measure").
//
//   node scripts/eval-index.mjs <dir>... [--out results.csv]   # every run under the folders: one CSV line per run, model, style
//   node scripts/eval-index.mjs <dir>... --compare <runA> <runB> # side by side, only when the two runs can be compared
//   node scripts/eval-index.mjs <dir>... --compare <a> <b> --release  # two app versions as users get them, same phone
//   node scripts/eval-index.mjs --synthesize <runId.jsonl> --device "Xiaomi POCO F3"  # a manifest for a 2.1 run
//
// Reads, under each folder: <runId>.manifest.json (the phone and desktop runners write it), <runId>.jsonl (the rows) and
// *judgments*.jsonl (boar-bench's harness/judge.mjs). A run without a manifest is listed as "unknown" and never compared.
// Times leave out rows whose timing doesn't count (timingValid false: screen off or the phone hot). Needs only Node.
import { readFileSync, readdirSync, statSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { compareRuns, indexRuns, synthesizeManifest, toCsv } from "./lib/eval-index.mjs";

const args = process.argv.slice(2);
const at = (flag) => args.indexOf(flag);
if (at("--synthesize") >= 0) {
  // bench-preset.sh, after pulling a run from an app that writes no manifest (2.1): written once, never over a real one.
  const file = args[at("--synthesize") + 1];
  const device = at("--device") >= 0 ? args[at("--device") + 1] : "";
  const rows = readFileSync(file, "utf8").split("\n").filter((l) => l.trim()).map((l) => JSON.parse(l));
  const m = synthesizeManifest(rows, { device });
  const dest = file.replace(/\.jsonl$/, ".manifest.json");
  writeFileSync(dest, JSON.stringify(m, null, 2) + "\n", { flag: "wx" });
  console.log(`synthesized manifest -> ${dest}`);
  process.exit(0);
}
const out = at("--out") >= 0 ? args[at("--out") + 1] : null;
const cmp = at("--compare") >= 0 ? args.slice(at("--compare") + 1, at("--compare") + 3) : null;
const skip = new Set([out, ...(cmp ?? [])].filter(Boolean));
const dirs = args.filter((a, i) => !a.startsWith("--") && !skip.has(a) && args[i - 1] !== "--out");
const release = args.includes("--release");
if (dirs.length === 0) {
  console.error("usage: node scripts/eval-index.mjs <dir>... [--out results.csv] [--compare <runA> <runB>]");
  process.exit(1);
}

function* walk(d) {
  for (const name of readdirSync(d)) {
    const p = join(d, name);
    let s;
    try { s = statSync(p); } catch { continue; }
    if (s.isDirectory()) yield* walk(p);
    else yield p;
  }
}
const lines = (p) => readFileSync(p, "utf8").split("\n").filter((l) => l.trim()).flatMap((l) => { try { return [JSON.parse(l)]; } catch { return []; } });

const manifests = [];
const rows = [];
const judgments = [];
const seenRows = new Set();
for (const d of dirs) for (const p of walk(d)) {
  if (p.endsWith(".manifest.json")) { try { manifests.push(JSON.parse(readFileSync(p, "utf8"))); } catch { /* not a manifest */ } }
  else if (p.endsWith(".jsonl") && /judgments/.test(p)) judgments.push(...lines(p));
  else if (p.endsWith(".jsonl")) for (const r of lines(p)) {
    if (!r.runId || !r.queryId) continue;
    // The same run pulled twice (eval-out and a copy): each row once.
    const k = `${r.runId}|${r.configId ?? r.modelId}|${r.style ?? r.personalityId ?? ""}|${r.queryId}`;
    if (!seenRows.has(k)) { seenRows.add(k); rows.push(r); }
  }
}
const runs = indexRuns({ manifests, rows, judgments });

if (cmp) {
  const c = compareRuns(runs, cmp[0], cmp[1], { release });
  if (!c.ok) {
    console.error(`NOT comparable: ${cmp[0]} vs ${cmp[1]}`);
    for (const r of c.reasons) console.error(`- ${r}`);
    process.exit(2);
  }
  const fmt = (r) => `${r.runId} ${r.model} ${r.style}: ${r.ok}/${r.answers} ok, whole answer median ${r.medianTotalMs == null ? "—" : (r.medianTotalMs / 1000).toFixed(1) + " s"}` +
    `${r.untimed ? ` (${r.untimed} untimed)` : ""}, judge ${r.judge || "none"}${r.meanCorrectness == null ? "" : `, correctness ${r.meanCorrectness.toFixed(2)}`}`;
  console.log(release ? `comparable as releases: ${c.a[0].kind}, ${c.a[0].device}, each version with its own library`
    : `comparable: ${c.a[0].kind}, packs ${c.a[0].packs || "none"}, creativity ${c.a[0].creativity || "?"}`);
  for (const r of [...c.a, ...c.b]) console.log(fmt(r));
} else {
  const csv = toCsv(runs);
  if (out) { writeFileSync(out, csv); console.log(`${runs.length} lines (${manifests.length} manifests, ${judgments.length} verdicts) -> ${out}`); }
  else process.stdout.write(csv);
}
