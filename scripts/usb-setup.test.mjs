// node --test scripts/usb-setup.test.mjs
import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { installHelp, isSplitGguf, onePick, pickOfKind, uniqueSends, manifestFor, ownStatus, javaMajor, checkArchitecture, customEntry, ggufInfo, ggufInfoFromBuffer, loadCatalog, allPacks, takesUsbImport, packsFor, parseArgs, parseDfAvailable, parseHfLink,
  parseMemTotal, parsePicks, recommendedModel, spaceNeeded, supportedArchitectures } from "./usb-setup.mjs";

function gguf(kvs) {
  const u32 = (n) => { const b = Buffer.alloc(4); b.writeUInt32LE(n); return b; };
  const u64 = (n) => { const b = Buffer.alloc(8); b.writeBigUInt64LE(BigInt(n)); return b; };
  const str = (s) => Buffer.concat([u64(Buffer.byteLength(s)), Buffer.from(s)]);
  const parts = [Buffer.from("GGUF"), u32(3), u64(0), u64(kvs.length)];
  for (const [k, v] of kvs) { parts.push(str(k)); if (typeof v === "string") parts.push(u32(8), str(v)); else parts.push(u32(4), u32(v)); }
  return Buffer.concat(parts);
}
const tmp = mkdtempSync(path.join(tmpdir(), "usb-setup-"));
const cat = loadCatalog();

test("a GGUF header gives its architecture and whether it has a chat template", () => {
  const f = path.join(tmp, "m.gguf");
  writeFileSync(f, gguf([["general.alignment", 32], ["general.architecture", "qwen3"], ["tokenizer.chat_template", "{{x}}"]]));
  assert.deepEqual(ggufInfo(f), { architecture: "qwen3", chatTemplate: true });
  assert.throws(() => ggufInfoFromBuffer(Buffer.from("hello")), /not a GGUF/);
});

test("a header cut short keeps what it found", () => {
  const b = gguf([["general.architecture", "llama"], ["tokenizer.chat_template", "x".repeat(1000)]]);
  assert.equal(ggufInfoFromBuffer(b.subarray(0, b.length - 200)).architecture, "llama");
});

test("an encoder or an architecture llama.cpp lacks is refused", () => {
  const archs = new Set(["qwen3", "bert"]);
  assert.throws(() => checkArchitecture({ architecture: "bert" }, archs, "x"), /isn't a model that writes answers/);
  assert.throws(() => checkArchitecture({ architecture: "mamba9" }, archs, "x"), /doesn't run mamba9/);
  checkArchitecture({ architecture: "qwen3" }, archs, "x");
});

test("architectures come from llama-arch.cpp", () => {
  const f = path.join(tmp, "arch.cpp");
  writeFileSync(f, '{ LLM_ARCH_LLAMA,  "llama" },\n { LLM_ARCH_QWEN3, "qwen3" }, // x');
  assert.deepEqual([...supportedArchitectures(f)], ["llama", "qwen3"]);
  assert.equal(supportedArchitectures(path.join(tmp, "none.cpp")), null);
});

test("Hugging Face links: a repo, a tree, and a file", () => {
  assert.deepEqual(parseHfLink("hf.co/unsloth/Qwen3-1.7B-GGUF"), { repo: "unsloth/Qwen3-1.7B-GGUF", rev: "main", file: null });
  assert.deepEqual(parseHfLink("https://huggingface.co/a/b/tree/v2"), { repo: "a/b", rev: "v2", file: null });
  assert.deepEqual(parseHfLink("https://huggingface.co/a/b/resolve/main/dir/M%20Q4.gguf"), { repo: "a/b", rev: "main", file: "dir/M Q4.gguf" });
  assert.throws(() => parseHfLink("https://example.com/a/b"), /not a Hugging Face link/);
});

test("picks: lists and ranges, nothing outside the list", () => {
  assert.deepEqual(parsePicks("3, 1 5-6", 6), [1, 3, 5, 6]);
  assert.throws(() => parsePicks("7", 6), /isn't in the list/);
  assert.throws(() => parsePicks("x", 6), /isn't a number/);
});

test("phone facts from df and meminfo", () => {
  assert.equal(parseDfAvailable("Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/fuse 100 40 60 40% /storage/emulated\n"), 60 * 1024);
  assert.equal(parseMemTotal("MemTotal:        7654321 kB\nMemFree: 1 kB"), 7654321 * 1024);
});

test("the phone needs everything sent, one more copy of the biggest file, and a margin", () => {
  assert.equal(spaceNeeded([10, 30]), 10 + 30 + 30 + 500 * 1024 * 1024);
});

test("the suggestion follows setup: LFM3-BR in Portuguese, the 4B from 10 GiB of RAM", () => {
  assert.equal(recommendedModel(cat, "pt", 8e9), "lfm3-1.7b-br-q4km");
  assert.equal(recommendedModel(cat, "en", 12 * 1024 ** 3), "qwen3-4b-instruct-2507-q4km");
  assert.equal(recommendedModel(cat, "en", 8 * 1024 ** 3), "qwen3-1.7b-q4km");
});

test("packs for a language: Wikipedia sizes first, smallest first, then topics", () => {
  const en = packsFor(cat, "en");
  assert.equal(en[0].id, "wiki-vital5-en-5500c-r2");
  assert.ok(en.every((p) => (p.language ?? "en") === "en"));
  assert.ok(packsFor(cat, "pt").some((p) => p.id === "wiki-vida-pratica-pt-topic-r2"));
});

test("your own model is listed like one added from Hugging Face", () => {
  const e = customEntry("Ling-3.0-Tiny Q4_0.gguf", 5, "a".repeat(64), { chatTemplate: true });
  assert.equal(e.id, "custom-ling-3.0-tiny-q4-0-aaaaaaaa");
  assert.equal(e.filename, "models/custom-ling-3.0-tiny-q4-0-aaaaaaaa.gguf");
  assert.equal(e.kind, "llm");
});

test("arguments", () => {
  const o = parseArgs(["--yes", "--language", "pt", "--model", "a", "--pack", "p", "--pack", "q", "--hf", "hf.co/a/b"]);
  assert.deepEqual([o.yes, o.language, o.models, o.packs, o.hf], [true, "pt", ["a"], ["p", "q"], ["hf.co/a/b"]]);
  assert.throws(() => parseArgs(["--language", "fr"]), /en or pt/);
});

test("Java's major version, old and new numbering", () => {
  assert.equal(javaMajor('openjdk version "17.0.14" 2025-01-21'), 17);
  assert.equal(javaMajor('openjdk version "25.0.5.1" 2026-11-17'), 25);
  assert.equal(javaMajor('java version "1.8.0_402"'), 8);
  assert.equal(javaMajor("nothing"), null);
});

test("a refused install says what to turn on", () => {
  assert.match(installHelp("Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]"), /Install via USB/);
  assert.match(installHelp("INSTALL_FAILED_UPDATE_INCOMPATIBLE"), /another key/);
});

test("all takes the biggest Wikipedia size of each series and every topic pack", () => {
  const list = [
    { id: "w1", series: "wiki-en", sizeBytes: 1 }, { id: "w2", series: "wiki-en", sizeBytes: 2 },
    { id: "w3", series: "wiki-en", sizeBytes: 3 }, { id: "w4", series: "wiki-en", sizeBytes: 4 },
    { id: "arts", sizeBytes: 5 }, { id: "survival", sizeBytes: 6 },
  ];
  assert.deepEqual(allPacks(list).map((p) => p.id), ["w4", "arts", "survival"]);
});

test("two files with the same name but other contents get their own ids", () => {
  const a = customEntry("model.gguf", 5, "a".repeat(64), { chatTemplate: true });
  const b = customEntry("model.gguf", 5, "b".repeat(64), { chatTemplate: true });
  assert.notEqual(a.id, b.id);
  assert.notEqual(a.filename, b.filename);
});

test("only builds after 2_3_0 take files over USB", () => {
  assert.equal(takesUsbImport("2.3.0"), false);
  assert.equal(takesUsbImport("2.2.0"), false);
  assert.equal(takesUsbImport("2.3.0-rc1"), false);
  assert.equal(takesUsbImport("2.3.0-15-gebc0c8e"), true);
  assert.equal(takesUsbImport("2.3.1"), true);
  assert.equal(takesUsbImport("2.4.0"), true);
  assert.equal(takesUsbImport("2.3.0-dev"), true);
});

test("a file picked twice is sent once (PR 206 review)", () => {
  const s = (name) => ({ name, size: 1 });
  assert.deepEqual(uniqueSends([s("a.sqlite"), s("b.gguf"), s("a.sqlite")]).map((x) => x.name), ["a.sqlite", "b.gguf"]);
});

test("import.json names this push and every file it sends", () => {
  const m = manifestFor({ language: "pt", active: "q", customs: [], sends: [{ name: "embedding.gguf" }, { name: "p.sqlite" }], transfer: "t-1" });
  assert.equal(m.transfer, "t-1");
  assert.deepEqual(m.files, ["embedding.gguf", "p.sqlite"]);
});

test("a status from another push is not this one's", () => {
  assert.equal(ownStatus({ state: "done", transfer: "old" }, "new"), null);
  assert.equal(ownStatus({ state: "done", transfer: "new" }, "new").state, "done");
  assert.equal(ownStatus(null, "new"), null);
});

test("a split model part is refused, a whole one is not", () => {
  assert.equal(isSplitGguf("/x/qwen-00001-of-00003.gguf"), true);
  assert.equal(isSplitGguf("/x/qwen3-1.7b-q4.gguf"), false);
});

test("a single choice takes one number on the list, nothing else", () => {
  assert.equal(onePick("2", 3), 2);
  assert.equal(onePick(" 1 ", 3), 1);
  assert.equal(onePick("1,2", 3), null);
  assert.equal(onePick("4", 3), null);
  assert.equal(onePick("", 3), null);
  assert.equal(onePick("0", 3), null);
});

test("--model takes only answer models and --pack only packs", () => {
  const llms = [{ id: "qwen3-1.7b" }], packs = [{ id: "wiki-vital" }];
  assert.equal(pickOfKind(llms, "qwen3-1.7b", "an answer model").id, "qwen3-1.7b");
  assert.throws(() => pickOfKind(llms, "wiki-vital", "an answer model"), /isn't an answer model/);
  assert.throws(() => pickOfKind(packs, "qwen3-1.7b", "a knowledge pack"), /isn't a knowledge pack/);
});

test("a file already on the phone still counts for BOAR's biggest copy", () => {
  assert.equal(spaceNeeded([10], [4000]), 10 + 4000 + 500 * 1024 * 1024);
});

test("a model name with dots in a row gets an id BOAR accepts (no ..)", () => {
  const e = customEntry("Qwen..Q4...K.gguf", 5, "b".repeat(64), { chatTemplate: true });
  assert.ok(!e.filename.includes(".."), e.filename);
  assert.match(e.filename, /^models\/[A-Za-z0-9][A-Za-z0-9._-]*\.gguf$/);
});
