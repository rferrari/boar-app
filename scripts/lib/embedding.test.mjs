import { chmodSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterAll, describe, expect, it } from "vitest";
import { embedChunks, useEmbeddingModel } from "./embedding.mjs";

const dir = mkdtempSync(join(tmpdir(), "boar-embedding-test-"));
afterAll(() => rmSync(dir, { recursive: true, force: true }));

describe("embedChunks through llama-embedding", () => {
  it("rejects when llama-embedding exits cleanly with output that isn't its JSON", async () => {
    const model = join(dir, "model.gguf");
    writeFileSync(model, "not a model");
    const bin = join(dir, "llama-embedding");
    writeFileSync(bin, "#!/bin/sh\necho 'not json'\n");
    chmodSync(bin, 0o755);
    await useEmbeddingModel({ model, llamaBin: bin, dims: 4 });
    await expect(embedChunks([{ title: "a", body: "b" }], join(dir, "cache.f32"), 3)).rejects.toThrow();
  }, 10000);
});
