import { describe, it, expect } from "vitest";
import { indexRuns, compareRuns, synthesizeManifest, toCsv } from "./eval-index.mjs";

const manifest = (runId, over = {}) => ({
  runId, kind: "phone", appVersion: "2.2.0", buildCommit: "abc", device: "Xiaomi POCO F3",
  models: [{ id: "lfm3" }], packs: [{ id: "local-wiki-core-pt" }], searchModel: { id: "search", sha256: "beef" },
  styles: ["succinct"], creativity: "balanced", questionSets: ["portuguese-v1"], schema: 1, ...over,
});
const row = (runId, over = {}) => ({ runId, modelId: "lfm3", style: "succinct", queryId: "q1", outcome: "success", totalLatencyMs: 10000, ttftMs: 2000, ...over });
const judged = (runId, model, c) => ({ runId, queryId: "q1", order: "boarA", ok: true, judgeModel: `claude-${model}-x`, requestedModel: model, mapped: { boar: { correctness: c } } });

describe("eval index", () => {
  it("one line per run, model and style, with the manifest's conditions, the valid times and the judge", () => {
    const runs = indexRuns({
      manifests: [manifest("r1")],
      rows: [row("r1"), row("r1", { queryId: "q2", totalLatencyMs: 1045000, timingValid: false })],
      judgments: [judged("r1", "haiku", 4), { ...judged("r1", "haiku", 2), order: "boarB" }],
    });
    expect(runs).toHaveLength(1);
    const r = runs[0];
    expect(r.kind).toBe("phone");
    expect(r.answers).toBe(2);
    expect(r.untimed).toBe(1);
    expect(r.medianTotalMs).toBe(10000);
    expect(r.judge).toBe("haiku");
    expect(r.meanCorrectness).toBe(3);
    expect(r.packs).toBe("local-wiki-core-pt");
  });

  it("a run without a manifest is listed as unknown and never compared", () => {
    const runs = indexRuns({ manifests: [manifest("r1")], rows: [row("r1"), row("old")], judgments: [] });
    const old = runs.find((r) => r.runId === "old");
    expect(old.kind).toBe("unknown");
    expect(compareRuns(runs, "r1", "old").ok).toBe(false);
  });

  it("refuses to compare different judges, desktop with phone, or other packs; allows other models and builds", () => {
    const runs = indexRuns({
      manifests: [manifest("a"), manifest("b", { buildCommit: "def", models: [{ id: "qwen" }] }), manifest("d", { kind: "desktop" }),
        manifest("p", { packs: [{ id: "cp-enwiki-core" }] }), manifest("h")],
      rows: ["a", "b", "d", "p", "h"].map((id) => row(id)),
      judgments: [judged("a", "haiku", 3), judged("b", "haiku", 4), judged("h", "opus", 4), judged("d", "haiku", 3), judged("p", "haiku", 3)],
    });
    expect(compareRuns(runs, "a", "b").ok).toBe(true);
    const desk = compareRuns(runs, "a", "d");
    expect(desk.ok).toBe(false);
    expect(desk.reasons.join(" ")).toMatch(/kind/);
    expect(compareRuns(runs, "a", "p").reasons.join(" ")).toMatch(/packs/);
    expect(compareRuns(runs, "a", "h").reasons.join(" ")).toMatch(/judge/);
  });

  it("writes a CSV with a header", () => {
    const csv = toCsv(indexRuns({ manifests: [manifest("r1")], rows: [row("r1")], judgments: [] }));
    expect(csv.split("\n")[0]).toMatch(/^runId,kind,/);
    expect(csv).toMatch(/r1,phone,/);
  });

  it("a release comparison lets each version keep its own library and creativity, on the same phone, questions, styles and judge", () => {
    const runs = indexRuns({
      manifests: [
        manifest("v21", { appVersion: "2.1.0", packs: [{ id: "wiki-vital5-bge" }], searchModel: { id: "bge" }, creativity: undefined, synthesized: true }),
        manifest("v22"),
        manifest("x6", { device: "Xiaomi X6 Pro" }),
      ],
      rows: ["v21", "v22", "x6"].map((id) => row(id)),
      judgments: [judged("v21", "haiku", 3), judged("v22", "haiku", 4), judged("x6", "haiku", 4)],
    });
    expect(compareRuns(runs, "v21", "v22").ok).toBe(false);
    expect(compareRuns(runs, "v21", "v22", { release: true }).ok).toBe(true);
    expect(compareRuns(runs, "v22", "x6", { release: true }).reasons.join(" ")).toMatch(/device/);
  });

  it("writes a manifest for a run whose app wrote none (2.1), from its rows and the phone", () => {
    const m = synthesizeManifest([row("v21", { appVersion: "2.1.0", evalSetVersion: "fixed-v1" })], { device: "Xiaomi POCO F3" });
    expect(m).toMatchObject({ runId: "v21", kind: "phone", device: "Xiaomi POCO F3", appVersion: "2.1.0", synthesized: true, questionSets: ["fixed-v1"], styles: ["succinct"] });
  });

  it("verdicts count only for the model whose answers they judge", () => {
    const runs = indexRuns({
      manifests: [manifest("r1")],
      rows: [row("r1"), row("r1", { modelId: "qwen", queryId: "q9" })],
      judgments: [judged("r1", "haiku", 4), { ...judged("r1", "haiku", 1), queryId: "q9" }],
    });
    expect(runs.find((r) => r.model === "lfm3").meanCorrectness).toBe(4);
    expect(runs.find((r) => r.model === "qwen").meanCorrectness).toBe(1);
  });

  it("refuses runs that answered other questions from the same set", () => {
    const runs = indexRuns({ manifests: [manifest("a"), manifest("b")], rows: [row("a"), row("b", { queryId: "q2" })], judgments: [] });
    const c = compareRuns(runs, "a", "b");
    expect(c.ok).toBe(false);
    expect(c.reasons.join()).toMatch(/questions differ/);
  });

  it("refuses an ordinary comparison with a synthesized manifest, on another phone, or with the knowledge base off", () => {
    const rows = [row("a"), row("b"), row("c"), row("d")];
    const runs = indexRuns({
      manifests: [manifest("a"), manifest("b", { synthesized: true }), manifest("c", { device: "Xiaomi X6" }), manifest("d", { knowledgeBase: false })],
      rows, judgments: [],
    });
    expect(compareRuns(runs, "a", "b").reasons.join()).toMatch(/synthesized/);
    expect(compareRuns(runs, "a", "c").reasons.join()).toMatch(/device differs/);
    expect(compareRuns(runs, "a", "d").reasons.join()).toMatch(/knowledge base differs/);
  });
});
