// One index of every evaluation run (adam, Dec 8: "maybe we need to upgrade how we measure"): each run's manifest
// (<runId>.manifest.json, written by the phone and the desktop runners), its rows and the judge's verdicts. A comparison
// is refused unless both runs share where they ran, the packs, the search model, the styles, the creativity, the
// question sets and the judge: the 2.2 evolution numbers mixed all of these (24 of 64 rows).
import { median } from "./eval-report.mjs";

const keyOf = (m) => [
  m.kind,
  (m.packs ?? []).map((p) => p.id).sort().join(","),
  m.searchModel?.sha256 ?? m.searchModel?.id ?? "",
  (m.styles ?? []).slice().sort().join(","),
  m.creativity ?? "",
  m.knowledgeBase ?? "",
  (m.questionSets ?? []).slice().sort().join(","),
].join("|");

/** One line per run (and per model and style when a run has several). */
export function indexRuns({ manifests, rows, judgments }) {
  const byRun = new Map(manifests.map((m) => [m.runId, m]));
  const groups = new Map();
  for (const r of rows) {
    const k = `${r.runId}\u0000${r.modelId ?? r.configId ?? ""}\u0000${r.style ?? r.personalityId ?? ""}`;
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(r);
  }
  return [...groups.values()].map((g) => {
    const first = g[0];
    const m = byRun.get(first.runId);
    const timed = g.filter((r) => r.outcome === "success" && r.timingValid !== false);
    // A run of several models: each verdict belongs to the group that answered its question.
    const asked = new Set(g.map((r) => r.queryId));
    const js = judgments.filter((j) => j.runId === first.runId && asked.has(j.queryId) && j.ok !== false && j.mapped?.boar?.correctness != null);
    const judges = [...new Set(js.map((j) => j.requestedModel ?? j.judgeModel))];
    return {
      runId: first.runId,
      kind: m?.kind ?? "unknown",
      device: m?.device ?? "",
      appVersion: m?.appVersion ?? first.appVersion ?? "",
      buildCommit: m?.buildCommit ?? "",
      model: first.modelId ?? first.configId ?? "",
      style: first.style ?? first.personalityId ?? "",
      packs: (m?.packs ?? []).map((p) => p.id).join(" "),
      creativity: m?.creativity ?? "",
      questionSets: (m?.questionSets ?? [...new Set(g.map((r) => r.evalSetVersion).filter(Boolean))]).join(" "),
      answers: g.length,
      ok: g.filter((r) => r.outcome === "success").length,
      untimed: g.filter((r) => r.timingValid === false).length,
      medianTotalMs: median(timed.map((r) => r.totalLatencyMs)),
      medianTtftMs: median(timed.map((r) => r.ttftMs)),
      judge: judges.join(" "),
      judgedVerdicts: js.length,
      meanCorrectness: js.length ? js.reduce((s, j) => s + j.mapped.boar.correctness, 0) / js.length : null,
      queryIds: [...asked].sort(),
      comparisonKey: m ? keyOf(m) : null,
      manifest: m ?? null,
    };
  });
}

/**
 * Whether runs [a] and [b] can be compared, and why not. [release]: two app versions as users get them (2.1 vs 2.2), each
 * with its own library, search model and creativity; then the phone must be the same one instead.
 */
export function compareRuns(runs, a, b, { release = false } = {}) {
  const ra = runs.filter((r) => r.runId === a);
  const rb = runs.filter((r) => r.runId === b);
  const reasons = [];
  if (!ra.length || !rb.length) return { ok: false, reasons: [`run not found: ${!ra.length ? a : b}`] };
  const ma = ra[0].manifest;
  const mb = rb[0].manifest;
  if (!ma || !mb) reasons.push(`no manifest for ${!ma ? a : b}: its conditions are unknown`);
  else {
    if (ma.kind !== mb.kind) reasons.push(`kind differs: ${ma.kind} vs ${mb.kind}`);
    const ids = (m) => (m.packs ?? []).map((p) => p.id).sort().join(",");
    const sm = (m) => m.searchModel?.sha256 ?? m.searchModel?.id ?? "";
    // A phone run's times belong to its phone, in either comparison.
    if (ma.kind === "phone" && ((ma.device ?? "") !== (mb.device ?? "") || !ma.device)) reasons.push(`device differs: ${ma.device || "?"} vs ${mb.device || "?"}`);
    if (!release) {
      // A synthesized manifest doesn't know the packs, search model or creativity: only a release comparison takes it.
      if (ma.synthesized || mb.synthesized) reasons.push(`synthesized manifest (${ma.synthesized ? a : b}): its packs and search are unknown`);
      if ((ma.knowledgeBase ?? null) !== (mb.knowledgeBase ?? null)) reasons.push(`knowledge base differs: ${ma.knowledgeBase} vs ${mb.knowledgeBase}`);
      if (ids(ma) !== ids(mb)) reasons.push(`packs differ: ${ids(ma) || "none"} vs ${ids(mb) || "none"}`);
      if (sm(ma) !== sm(mb)) reasons.push("search model differs");
    }
    if ((ma.styles ?? []).slice().sort().join() !== (mb.styles ?? []).slice().sort().join()) reasons.push("styles differ");
    if (!release && (ma.creativity ?? "") !== (mb.creativity ?? "")) reasons.push(`creativity differs: ${ma.creativity} vs ${mb.creativity}`);
    if ((ma.questionSets ?? []).slice().sort().join() !== (mb.questionSets ?? []).slice().sort().join()) reasons.push("question sets differ");
  }
  // The same set name can hold other questions (a subset run, a later edit): compare the questions answered.
  const qs = (rs) => [...new Set(rs.flatMap((r) => r.queryIds ?? []))].sort().join(",");
  if (qs(ra) !== qs(rb)) reasons.push("questions differ: not the same question ids answered");
  const ja = ra[0].judge;
  const jb = rb[0].judge;
  if (ja && jb && ja !== jb) reasons.push(`judge differs: ${ja} vs ${jb}`);
  return { ok: reasons.length === 0, reasons, a: ra, b: rb };
}

const COLUMNS = ["runId", "kind", "device", "appVersion", "buildCommit", "model", "style", "packs", "creativity", "questionSets",
  "answers", "ok", "untimed", "medianTotalMs", "medianTtftMs", "judge", "judgedVerdicts", "meanCorrectness"];
const cell = (v) => {
  const s = v == null ? "" : typeof v === "number" ? String(Math.round(v * 1000) / 1000) : String(v);
  return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s;
};
export function toCsv(runs) {
  return [COLUMNS.join(","), ...runs.map((r) => COLUMNS.map((c) => cell(r[c])).join(","))].join("\n") + "\n";
}

/**
 * A manifest for a run whose app writes none (2.1 and older), from its rows and what adb reads of the phone: marked
 * synthesized, with no packs (the app's own library, unknown from outside).
 */
export function synthesizeManifest(rows, { device }) {
  const first = rows[0] ?? {};
  return {
    runId: first.runId, kind: "phone", createdAt: first.createdAt ?? null, appVersion: first.appVersion ?? null, buildCommit: null,
    device, models: [...new Set(rows.map((r) => r.modelId).filter(Boolean))].map((id) => ({ id })), packs: [], searchModel: null,
    styles: [...new Set(rows.map((r) => r.style ?? r.personalityId).filter(Boolean))],
    creativity: null, questionSets: [...new Set(rows.map((r) => r.evalSetVersion).filter(Boolean))], schema: 1, synthesized: true,
  };
}
