#!/usr/bin/env node
// USB offline setup: BOAR on a phone that never goes online, not even for setup. This computer downloads the models and
// knowledge packs you pick, checks each one, and pushes them over USB into BOAR's own folder on the phone
// (Android/data/<app>/files/usb-import/, which adb can write on a release build). BOAR moves them in, checks each SHA-256
// again (UsbImporter), and opens on the chat with no setup. Run it again later to add a pack or a model.
//
//   make start → "Set up a phone offline over USB"     (guided: asks every question)
//   node scripts/usb-setup.mjs                          (the same)
//   node scripts/usb-setup.mjs --list                   (what the catalog offers)
//   node scripts/usb-setup.mjs --yes --language en --model qwen3-1.7b-q4km --pack wiki-vital5-en-5500c-r2 \
//        [--model-file <file.gguf>] [--hf <Hugging Face link to a .gguf>] [--package team.sopa.boar] [--serial <id>]
//
// Your own model (a file, or a Hugging Face link) is checked before it's sent: a GGUF text model whose architecture this
// checkout's llama.cpp knows. A Hugging Face file is checked against the SHA-256 Hugging Face publishes for it.
// Downloads are cached in build/usb-setup/downloads/ and resume. Nothing here uninstalls BOAR or deletes its data.
import { spawnSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import { closeSync, createReadStream, existsSync, mkdirSync, openSync, readdirSync, readFileSync, readSync, realpathSync, rmSync, statSync, writeFileSync } from "node:fs";
import path from "node:path";
import { createInterface } from "node:readline/promises";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const AN = path.join(ROOT, "android-native");
const CATALOG = path.join(AN, "app/src/main/assets/boar-data/catalog.json");
const ARCH_SRC = path.join(AN, "engine/src/main/cpp/llama.cpp/src/llama-arch.cpp");
const WORK = path.join(ROOT, "build/usb-setup");
const DOWNLOADS = path.join(WORK, "downloads");
const PACKAGES = ["team.sopa.boar", "team.sopa.boar.custom", "team.sopa.boar.debug", "team.sopa.boar.labs"];
/** Room the phone keeps after the import, as the app asks (UsbImporter.SPACE_MARGIN_BYTES). */
const MARGIN = 500 * 1024 * 1024;
const NOT_ANSWER_MODELS = ["clip", "bert", "nomic-bert", "t5encoder", "jina-bert-v2", "modern-bert"];

const bold = (s) => `\x1b[1m${s}\x1b[0m`;
const gb = (b) => (b / 1e9).toFixed(2) + " GB";
class Stop extends Error {}
const stop = (msg) => { throw new Stop(msg); };

// ---- pure helpers (tested in usb-setup.test.mjs) -------------------------------------------------------------------

/** The files to send, each once: a pack picked twice (--pack twice, or in a list and in "all") is sent and counted once. */
export function uniqueSends(sends) {
  const seen = new Set();
  return sends.filter((s) => !seen.has(s.name) && seen.add(s.name));
}

/**
 * import.json: the choices, plus this push's id and every file it sends. BOAR imports only those (a file an earlier,
 * stopped push left is not taken as picked), says which it left out, and repeats the id in status.json.
 */
export function manifestFor({ language, active, customs, sends, transfer }) {
  return { transfer, language, activeModelId: active, models: customs.map((c) => c.entry), files: sends.map((s) => s.name) };
}

/** BOAR's status for this push only: one with another push's id (an earlier run still finishing) is not ours. */
export function ownStatus(st, transfer) {
  return st && st.transfer === transfer ? st : null;
}

export function parseArgs(argv) {
  const o = { models: [], modelFiles: [], hf: [], packs: [], language: null, active: null, serial: null, pkg: null, list: false, yes: false };
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i], next = () => { const v = argv[++i]; if (v === undefined) stop(`${a} needs a value`); return v; };
    switch (a) {
      case "--list": o.list = true; break;
      case "--yes": o.yes = true; break;
      case "--model": o.models.push(next()); break;
      case "--model-file": o.modelFiles.push(next()); break;
      case "--hf": o.hf.push(next()); break;
      case "--pack": o.packs.push(next()); break;
      case "--language": o.language = next(); break;
      case "--active": o.active = next(); break;
      case "--serial": o.serial = next(); break;
      case "--package": o.pkg = next(); break;
      default: stop(`unknown option ${a} (see the header of scripts/usb-setup.mjs)`);
    }
  }
  if (o.language && !["en", "pt"].includes(o.language)) stop("--language is en or pt");
  return o;
}

export function loadCatalog(file = CATALOG) {
  const models = JSON.parse(readFileSync(file, "utf8")).models.filter((m) => !m.testOnly);
  return {
    llms: models.filter((m) => m.kind === "llm" && !m.engine && !m.hidden),
    search: models.filter((m) => m.kind === "embedding" && m.required),
    packs: models.filter((m) => m.kind === "corpus" && m.format === "sqlite-pack" && !m.hidden),
    byId: new Map(models.map((m) => [m.id, m])),
  };
}

/** The packs for a language: the Wikipedia sizes (one series) first, smallest first, then the topic packs. */
export function packsFor(cat, language) {
  const mine = cat.packs.filter((p) => (p.language ?? "en") === language);
  const wiki = mine.filter((p) => p.series).sort((a, b) => a.sizeBytes - b.sizeBytes);
  return [...wiki, ...mine.filter((p) => !p.series).sort((a, b) => (a.displayName || a.label).localeCompare(b.displayName || b.label))];
}

/** "all": the biggest Wikipedia size of each series (it holds every article of the smaller ones) and every topic pack. */
export function allPacks(list) {
  const biggest = new Map();
  for (const p of list) if (p.series && !(biggest.get(p.series)?.sizeBytes >= p.sizeBytes)) biggest.set(p.series, p);
  return list.filter((p) => (p.series ? biggest.get(p.series) === p : true));
}

/**
 * Whether a BOAR of this version takes files over USB: releases after 2.3.0, and builds from source after the 2.3.0 tag
 * ("2.3.0-15-gebc0c8e", or "2.3.0-dev" without tags). 2.3.0 itself and its release candidates don't.
 */
export function takesUsbImport(version) {
  const m = String(version).trim().match(/^(\d+)\.(\d+)\.(\d+)(?:-(.+))?$/);
  if (!m) return true; // a version this script can't read: let BOAR's own answer decide
  const cmp = [1, 2, 3].map((i) => Number(m[i]) - [2, 3, 0][i - 1]).find((d) => d !== 0) ?? 0;
  if (cmp !== 0) return cmp > 0;
  return !!m[4] && (/^\d+-g[0-9a-f]+/.test(m[4]) || m[4] === "dev");
}

/** "1,3, 5-7" → [1,3,5,6,7]; anything out of 1..max is an error. */
export function parsePicks(text, max) {
  const out = new Set();
  for (const part of text.split(/[,\s]+/).filter(Boolean)) {
    const m = part.match(/^(\d+)(?:-(\d+))?$/);
    if (!m) throw new Error(`"${part}" isn't a number`);
    const [a, b] = [Number(m[1]), Number(m[2] ?? m[1])];
    for (let i = Math.min(a, b); i <= Math.max(a, b); i++) { if (i < 1 || i > max) throw new Error(`${i} isn't in the list`); out.add(i); }
  }
  return [...out].sort((x, y) => x - y);
}

/** A Hugging Face link: hf.co/owner/repo, huggingface.co/owner/repo[/tree/<rev>[/dir]], or …/resolve|blob/<rev>/<file>. */
export function parseHfLink(text) {
  const u = new URL(/^https?:\/\//.test(text) ? text : "https://" + text);
  if (!["huggingface.co", "hf.co", "www.huggingface.co"].includes(u.hostname)) throw new Error("not a Hugging Face link");
  const parts = u.pathname.split("/").filter(Boolean);
  if (parts.length < 2) throw new Error("the link needs owner/repo");
  const repo = `${parts[0]}/${parts[1]}`;
  const [kind, rev, ...rest] = parts.slice(2);
  if ((kind === "resolve" || kind === "blob") && rev && rest.length) return { repo, rev, file: decodeURIComponent(rest.join("/")) };
  return { repo, rev: kind === "tree" && rev ? rev : "main", file: null };
}

/** The phone's free bytes from `df -k <dir>` output (the Available column). */
export function parseDfAvailable(text) {
  const line = text.trim().split("\n").filter((l) => !/^Filesystem/i.test(l)).pop() ?? "";
  const cols = line.trim().split(/\s+/);
  const kb = Number(cols[3]);
  return Number.isFinite(kb) ? kb * 1024 : null;
}

/** RAM in bytes from /proc/meminfo. */
export function parseMemTotal(text) {
  const m = text.match(/MemTotal:\s+(\d+)\s+kB/);
  return m ? Number(m[1]) * 1024 : null;
}

/** What the phone needs free: everything sent (it sits in the USB folder first), plus one file's copy and a margin. */
export function spaceNeeded(sizes, staged = []) {
  // A staged file isn't pushed again, but BOAR still copies it into its own files: it counts for the biggest copy (PR 206 review).
  return sizes.reduce((s, b) => s + b, 0) + Math.max(0, ...sizes, ...staged) + MARGIN;
}

/** The app's suggestion, as setup's SetupModel.recommended: Portuguese gets LFM3-BR; 10 GiB of RAM or more gets the 4B. */
export function recommendedModel(cat, language, ramBytes) {
  if (language === "pt") { const pt = cat.llms.find((m) => m.language === "pt"); if (pt) return pt.id; }
  return ramBytes && ramBytes >= 10 * 1024 ** 3 ? "qwen3-4b-instruct-2507-q4km" : "qwen3-1.7b-q4km";
}

export function supportedArchitectures(src = ARCH_SRC) {
  if (!existsSync(src)) return null;
  return new Set([...readFileSync(src, "utf8").matchAll(/\{\s*LLM_ARCH_[A-Z0-9_]+,\s*"([^"]+)"\s*\}/g)].map((m) => m[1]));
}

/** general.architecture and whether tokenizer.chat_template is there, from the start of a GGUF file (v2, v3). */
export function ggufInfoFromBuffer(buf) {
  let p = 0;
  const u32 = () => { const v = buf.readUInt32LE(p); p += 4; return v; };
  const u64 = () => { const v = Number(buf.readBigUInt64LE(p)); p += 8; return v; };
  const str = () => { const len = u64(); const s = buf.toString("utf8", p, p + len); p += len; return s; };
  if (buf.toString("ascii", 0, 4) !== "GGUF") throw new Error("not a GGUF file");
  p = 4; const version = u32(); if (version < 2) throw new Error(`GGUF version ${version} is too old`);
  u64(); const kvCount = u64();
  const SIZES = { 0: 1, 1: 1, 2: 2, 3: 2, 4: 4, 5: 4, 6: 4, 7: 1, 10: 8, 11: 8, 12: 8 };
  const skip = (type) => {
    if (type === 8) { str(); return; }
    if (type === 9) { const t = u32(), len = u64(); for (let i = 0; i < len; i++) skip(t); return; }
    if (!(type in SIZES)) throw new Error(`unknown GGUF value type ${type}`);
    p += SIZES[type];
  };
  const out = { architecture: null, chatTemplate: false };
  try {
    for (let i = 0; i < kvCount; i++) {
      const key = str(), type = u32();
      if (key === "general.architecture" && type === 8) out.architecture = str();
      else if (key === "tokenizer.chat_template") { out.chatTemplate = true; skip(type); }
      else skip(type);
    }
  } catch (e) { if (!(e instanceof RangeError)) throw e; } // the header runs past what was read: keep what was found
  return out;
}

export function ggufInfo(file) {
  const fd = openSync(file, "r");
  try { const buf = Buffer.alloc(32 * 1024 * 1024); const n = readSync(fd, buf, 0, buf.length, 0); return ggufInfoFromBuffer(buf.subarray(0, n)); }
  finally { closeSync(fd); }
}

/** A model the catalog doesn't have, as the app lists models added from Hugging Face (BoarServices.addDiscovered). */
export function customEntry(name, sizeBytes, sha256, info, sourceUrl = "") {
  const base = name.replace(/\.gguf$/i, "");
  // The first 8 of its SHA-256 keep two files with the same name apart; the same file twice stays one. Dots in a row
  // become one: BOAR refuses a name with ".." (PR 206 review).
  const id = "custom-" + base.toLowerCase().replace(/[^a-z0-9.]+/g, "-").replace(/\.{2,}/g, ".").replace(/^[-.]+|[-.]+$/g, "") + "-" + sha256.slice(0, 8).toLowerCase();
  return {
    id, kind: "llm", label: base, displayName: base, filename: `models/${id}.gguf`, sizeBytes, sha256, sourceUrl,
    license: "unknown", description: "Added over USB from a computer. Not vetted by BOAR.", required: false,
    capabilities: { roles: ["fast"], usesChatTemplate: info.chatTemplate },
  };
}

/** One part of a split model (model-00001-of-00002.gguf): llama.cpp can't load it alone, renamed (CodeRabbit). */
export function isSplitGguf(name) {
  return /-\d{5}-of-\d{5}\.gguf$/i.test(name);
}

/** One number from 1 to [count], or null: a single-choice answer that is empty, a list or out of range is asked again. */
export function onePick(answer, count) {
  const t = String(answer ?? "").trim();
  if (!/^\d+$/.test(t)) return null;
  const n = Number(t);
  return n >= 1 && n <= count ? n : null;
}

/** The catalog entry for [id] only if it is that kind: --model takes answer models, --pack knowledge packs (CodeRabbit). */
export function pickOfKind(list, id, what) {
  return list.find((m) => m.id === id) ?? stop(`${id} isn't ${what} in the catalog (--list)`);
}

export function checkArchitecture(info, archs, what) {
  if (!info.architecture) stop(`${what}: no general.architecture in its header`);
  if (NOT_ANSWER_MODELS.includes(info.architecture)) stop(`${what}: ${info.architecture} isn't a model that writes answers`);
  if (archs && !archs.has(info.architecture)) stop(`${what}: BOAR's llama.cpp doesn't run ${info.architecture} models`);
}

// ---- adb ---------------------------------------------------------------------------------------------------------------

function adb(serial, args, opts = {}) {
  const r = spawnSync("adb", [...(serial ? ["-s", serial] : []), ...args], { encoding: "utf8", stdio: ["ignore", opts.inherit ? "inherit" : "pipe", "pipe"] });
  return { ok: r.status === 0, out: (r.stdout ?? "").replace(/\r/g, ""), err: (r.stderr ?? "").trim() };
}
const shell = (serial, cmd) => adb(serial, ["shell", cmd]).out.trim();

function devices() {
  const r = spawnSync("adb", ["devices"], { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] });
  if (r.error) return null;
  return r.stdout.split("\n").slice(1).map((l) => l.trim().split(/\s+/)).filter((c) => c.length >= 2).map(([serial, state]) => ({ serial, state }));
}

function installedPackages(serial) {
  const out = shell(serial, "pm list packages team.sopa.boar");
  const ids = new Set(out.split("\n").map((l) => l.replace("package:", "").trim()));
  return PACKAGES.filter((p) => ids.has(p)).map((p) => ({ pkg: p, version: (shell(serial, `dumpsys package ${p} | grep -m1 versionName`).split("=")[1] ?? "?").trim() }));
}

// ---- downloads ---------------------------------------------------------------------------------------------------------

function sha256(file) {
  return new Promise((resolve, reject) => {
    const h = createHash("sha256");
    createReadStream(file).on("data", (d) => h.update(d)).on("end", () => resolve(h.digest("hex"))).on("error", reject);
  });
}

function curl(url, dest) {
  return spawnSync("curl", ["-fL", "--retry", "3", "-C", "-", "-o", dest, url], { stdio: ["ignore", "inherit", "inherit"] }).status === 0;
}

/** A file in the download cache, fetched when missing or short (resumes), then checked against [sha]. */
async function fetchChecked(name, urls, size, sha) {
  mkdirSync(DOWNLOADS, { recursive: true });
  const dest = path.join(DOWNLOADS, name);
  const have = () => (existsSync(dest) ? statSync(dest).size : 0);
  if (have() > size) rmSync(dest);
  for (const url of urls.filter(Boolean)) {
    if (have() === size) break;
    console.log(`downloading ${name} (${gb(size)}) from ${new URL(url).host}`);
    if (!curl(url, dest) && have() !== size) console.log(`  ${new URL(url).host} failed`);
  }
  if (have() !== size) stop(`${name}: downloaded ${have()} bytes, expected ${size}`);
  process.stdout.write(`checking ${name}… `);
  if ((await sha256(dest)) !== sha.toLowerCase()) { rmSync(dest); console.log(""); stop(`${name}: SHA-256 doesn't match; the file was removed, run again to download it`); }
  console.log("ok");
  return dest;
}

/** The .gguf files of a Hugging Face repo, with size and SHA-256 (from its tree API; the computer is online, the phone isn't). */
async function hfFiles(repo, rev) {
  const res = await fetch(`https://huggingface.co/api/models/${repo}/tree/${encodeURIComponent(rev)}?recursive=1`);
  if (!res.ok) stop(`Hugging Face: ${repo} (${res.status}${res.status === 401 ? ", private or gated" : ""})`);
  return (await res.json()).filter((f) => f.type === "file" && /\.gguf$/i.test(f.path) && f.lfs?.oid)
    .map((f) => ({ path: f.path, size: f.lfs.size ?? f.size, sha: f.lfs.oid, url: `https://huggingface.co/${repo}/resolve/${rev}/${f.path.split("/").map(encodeURIComponent).join("/")}` }));
}

/** The first 32 MB of a remote GGUF, to read its header before downloading gigabytes. */
async function remoteHeader(url) {
  const res = await fetch(url, { headers: { Range: "bytes=0-33554431" } });
  if (!res.ok && res.status !== 206) stop(`can't read ${url} (${res.status})`);
  return ggufInfoFromBuffer(Buffer.from(await res.arrayBuffer()));
}

// ---- the guided flow ---------------------------------------------------------------------------------------------------

async function main() {
  const o = parseArgs(process.argv.slice(2));
  const cat = loadCatalog();
  if (o.list) return printList(cat);
  const rl = o.yes ? null : createInterface({ input: process.stdin, output: process.stdout });
  const ask = async (q, def = "") => {
    if (!rl) return def;
    const a = (await rl.question(def ? `${q} [${def}] ` : `${q} `)).trim();
    return a || def;
  };
  const yesNo = async (q, def = true) => /^y/i.test(await ask(`${q} (y/n)`, def ? "y" : "n"));
  // One choice from a numbered list: asked again until the answer is one number on the list (CodeRabbit).
  const askOne = async (q, count, def) => {
    for (;;) {
      const n = onePick(await ask(q, def), count);
      if (n != null) return n;
      if (!rl) stop(`${q} needs one number from 1 to ${count}`);
      console.log(`  one number from 1 to ${count}, please`);
    }
  };
  try {
    console.log(bold("\nBOAR offline setup over USB") + "\nThis computer downloads what you pick and sends it to the phone. The phone never needs the internet.\n");

    // 1. The phone
    console.log(bold("The phone"));
    let serial = o.serial;
    for (;;) {
      const list = devices();
      if (list === null) stop("adb isn't installed. Install Android's platform tools (on Fedora: dnf install android-tools) and run this again.");
      const ready = list.filter((d) => d.state === "device");
      if (serial && ready.some((d) => d.serial === serial)) break;
      if (!serial && ready.length === 1) { serial = ready[0].serial; break; }
      if (!serial && ready.length > 1) {
        // Never a guess with --yes: gigabytes could go to the wrong phone (CodeRabbit).
        if (!rl) stop("more than one phone is connected: name one with --serial <id> (adb devices lists them)");
        ready.forEach((d, i) => console.log(`  ${i + 1}. ${d.serial}  ${shell(d.serial, "getprop ro.product.model")}`));
        serial = ready[(await askOne("Which phone?", ready.length, "1")) - 1].serial; break;
      }
      if (list.some((d) => d.state === "unauthorized")) console.log("The phone is asking to allow USB debugging. Unlock it and tap Allow (tick \"Always allow from this computer\").");
      else console.log([
        "No phone found. On the phone:",
        "  - Settings → About phone → tap Build number 7 times (turns on Developer options)",
        "  - Settings → System → Developer options → USB debugging: on",
        "  - Plug it into this computer with a USB cable that carries data",
      ].join("\n"));
      if (!rl) stop("no phone");
      await ask("Press Enter to look again (Ctrl-C to stop).");
    }
    const model = shell(serial, "getprop ro.product.model");
    const android = shell(serial, "getprop ro.build.version.release");
    const ram = parseMemTotal(shell(serial, "cat /proc/meminfo"));
    const free = parseDfAvailable(shell(serial, "df -k /sdcard"));
    console.log(`  ${model} (${serial}), Android ${android}, ${ram ? gb(ram) + " RAM" : "RAM unknown"}, ${free != null ? gb(free) + " free" : "free space unknown"}`);
    // BOAR takes files over USB only on Android 11 and later, where no other app can write its folder.
    const sdk = Number(shell(serial, "getprop ro.build.version.sdk"));
    if (sdk && sdk < 30) stop(`this phone runs Android ${android}: BOAR takes files over USB only on Android 11 or later`);

    // 2. BOAR on the phone
    console.log(bold("\nBOAR on the phone"));
    let pkg = o.pkg;
    const installed = installedPackages(serial);
    installed.forEach((p) => console.log(`  installed: ${p.pkg} ${p.version}`));
    if (!pkg) {
      if (installed.length === 0) {
        console.log("  BOAR isn't installed yet.");
        if (!rl) stop("BOAR isn't installed (install it first, or run without --yes)");
      }
      const choices = [...installed.map((p) => ({ label: `Use the BOAR already there (${p.pkg} ${p.version})`, pkg: p.pkg })),
        { label: "Install an APK file I have", apk: true }, { label: "Build BOAR from this source code and install it", build: true }];
      choices.forEach((c, i) => console.log(`  ${i + 1}. ${c.label}`));
      const c = choices[(await askOne("Pick one:", choices.length, "1")) - 1];
      if (c.pkg) pkg = c.pkg;
      else if (c.apk) pkg = installApk(serial, path.resolve((await ask("Path to the .apk:")).replace(/^~/, process.env.HOME)));
      else pkg = buildAndInstall(serial, installed.some((p) => p.pkg === "team.sopa.boar") ? ".custom" : "");
    } else if (!installed.some((p) => p.pkg === pkg)) stop(`${pkg} isn't installed on the phone`);
    const version = installedPackages(serial).find((p) => p.pkg === pkg)?.version;
    if (version && !takesUsbImport(version)) stop(`${pkg} ${version} can't take files over USB: it came before this feature. Run again and build BOAR from this source code.`);
    const dir = `/sdcard/Android/data/${pkg}/files/usb-import`;

    // 3. Language
    console.log(bold("\nLanguage"));
    let language = o.language;
    if (!language) language = (await ask("English or Portuguese? (en/pt)", "en")).toLowerCase().startsWith("p") ? "pt" : "en";
    console.log(`  ${language === "pt" ? "Portuguese" : "English"}`);

    // 4. Answer models
    console.log(bold("\nAnswer models") + " (the AI that writes the answers)");
    const rec = recommendedModel(cat, language, ram);
    const picked = { models: o.models.map((id) => pickOfKind(cat.llms, id, "an answer model")), customs: [] };
    if (rl && picked.models.length === 0) {
      cat.llms.forEach((m, i) => console.log(`  ${String(i + 1).padStart(2)}. ${(m.displayName || m.label).padEnd(28)} ${gb(m.sizeBytes).padStart(9)}${m.id === rec ? "  ← suggested for this phone" : ""}`));
      const def = String(cat.llms.findIndex((m) => m.id === rec) + 1);
      const nums = await ask("Numbers to include, e.g. 1,3 (Enter for the suggested one; 0 for none from this list):", def);
      if (nums !== "0") picked.models = parsePicks(nums, cat.llms.length).map((i) => cat.llms[i - 1]);
    }
    const archs = supportedArchitectures();
    if (!archs) console.log("  note: the llama.cpp submodule isn't checked out, so a model's architecture can't be checked (git submodule update --init)");
    const files = [...o.modelFiles], links = [...o.hf];
    if (rl) {
      while (await yesNo("Add your own model, from a .gguf file or a Hugging Face link?", false)) {
        const a = (await ask("A file path, or a Hugging Face link:")).replace(/^~/, process.env.HOME);
        if (/huggingface\.co|hf\.co/.test(a)) links.push(a); else files.push(a);
      }
    }
    for (const f of files) {
      const file = path.resolve(f);
      if (!existsSync(file)) stop(`${file}: no such file`);
      if (isSplitGguf(file)) stop(`${path.basename(file)} is one part of a split model; BOAR needs it as one .gguf file`);
      const info = ggufInfo(file);
      checkArchitecture(info, archs, path.basename(file));
      process.stdout.write(`checking ${path.basename(file)} (${info.architecture})… `);
      const entry = customEntry(path.basename(file), statSync(file).size, await sha256(file), info);
      console.log("ok");
      picked.customs.push({ entry, file });
    }
    for (const link of links) {
      const { repo, rev, file } = parseHfLink(link);
      const all = await hfFiles(repo, rev);
      if (all.length === 0) stop(`${repo} has no .gguf files`);
      let f = file ? all.find((x) => x.path === file) : null;
      if (file && !f) stop(`${repo}: no ${file}`);
      if (!f) {
        if (!rl) stop(`${link}: link to one file (…/resolve/main/<file>.gguf) when running with --yes`);
        all.forEach((x, i) => console.log(`  ${String(i + 1).padStart(2)}. ${x.path.padEnd(50)} ${gb(x.size).padStart(9)}`));
        f = all[(await askOne("Which file?", all.length)) - 1];
      }
      const info = await remoteHeader(f.url);
      checkArchitecture(info, archs, f.path);
      console.log(`  ${f.path}: ${info.architecture}, ${gb(f.size)}`);
      picked.customs.push({ entry: customEntry(path.basename(f.path), f.size, f.sha, info, f.url), url: f.url });
    }
    const modelIds = [...picked.models.map((m) => m.id), ...picked.customs.map((c) => c.entry.id)];
    // A BOAR this run installs starts empty: it needs an answer model; one that was already there may only get packs.
    if (modelIds.length === 0 && !installed.some((p) => p.pkg === pkg)) stop("pick at least one answer model: this BOAR has none yet");
    const active = o.active ?? modelIds[0] ?? null;

    // 5. Knowledge packs
    console.log(bold("\nKnowledge packs") + " (what BOAR searches for its answers)");
    let packs = o.packs.map((id) => pickOfKind(cat.packs, id, "a knowledge pack"));
    if (rl && packs.length === 0) {
      const list = packsFor(cat, language);
      list.forEach((p, i) => console.log(`  ${String(i + 1).padStart(2)}. ${(p.displayName || p.label).padEnd(48)} ${gb(p.sizeBytes).padStart(9)}`));
      const def = String(list.findIndex((p) => p.series) + 1);
      const nums = await ask("Numbers to include, e.g. 1,4,7 (Enter for the first Wikipedia pack; all for the biggest Wikipedia and every topic; 0 for none):", def);
      if (nums.trim().toLowerCase() === "all") packs = allPacks(list);
      else if (nums !== "0") packs = parsePicks(nums, list.length).map((i) => list[i - 1]);
    }

    // 6. Summary
    const search = cat.search;
    const sends = uniqueSends([
      ...search.map((a) => ({ name: path.basename(a.filename), size: a.sizeBytes, label: a.displayName || a.label, urls: [a.sourceUrl, a.fallbackUrl], sha: a.sha256 })),
      ...picked.models.map((a) => ({ name: path.basename(a.filename), size: a.sizeBytes, label: a.displayName || a.label, urls: [a.sourceUrl, a.fallbackUrl], sha: a.sha256 })),
      ...packs.map((a) => ({ name: path.basename(a.filename), size: a.sizeBytes, label: a.displayName || a.label, urls: [a.sourceUrl, a.fallbackUrl], sha: a.sha256 })),
      ...picked.customs.map((c) => ({ name: path.basename(c.entry.filename), size: c.entry.sizeBytes, label: c.entry.label + " (your model)", urls: [c.url], sha: c.entry.sha256, file: c.file })),
    ]);
    // Files a stopped push left on the phone at full size are overwritten, not added: they don't count again (CodeRabbit).
    const staged = new Set(sends.filter((s) => Number(shell(serial, `stat -c %s ${dir}/${s.name} 2>/dev/null`)) === s.size).map((s) => s.name));
    const need = spaceNeeded(sends.filter((s) => !staged.has(s.name)).map((s) => s.size), sends.filter((s) => staged.has(s.name)).map((s) => s.size));
    console.log(bold("\nSummary"));
    sends.forEach((s) => console.log(`  ${s.label.padEnd(48)} ${gb(s.size).padStart(9)}`));
    console.log(`  to ${model}, ${pkg}, ${language}${active ? `, starting on ${active}` : ""}`);
    console.log(`  the phone needs about ${gb(need)} free while BOAR moves the files in; it has ${free != null ? gb(free) : "?"}`);
    if (free != null && free < need) stop(`not enough space on the phone: free about ${gb(need - free)} more, or pick less`);
    if (!(await yesNo("Download what's missing, check it, and send it to the phone?"))) return console.log("Stopped. Nothing was sent.");

    // 7. Download and check on this computer
    console.log(bold("\nDownload and check"));
    for (const s of sends) s.local = s.file ?? (await fetchChecked(s.name, s.urls, s.size, s.sha));

    // 8. Send to the phone; the manifest goes last, so BOAR never starts on a half-sent folder
    console.log(bold("\nSend to the phone"));
    // BOAR creates its own files folder when it first opens; made by adb instead, the parents would be closed to BOAR
    // (CodeRabbit). So a BOAR never opened is opened once first.
    const filesDir = dir.replace(/\/usb-import$/, "");
    if (shell(serial, `[ -d ${filesDir} ] && echo yes`).trim() !== "yes") {
      adb(serial, ["shell", `monkey -p ${pkg} -c android.intent.category.LAUNCHER 1`]);
      for (let i = 0; i < 20 && shell(serial, `[ -d ${filesDir} ] && echo yes`).trim() !== "yes"; i++) await new Promise((r) => setTimeout(r, 1500));
      if (shell(serial, `[ -d ${filesDir} ] && echo yes`).trim() !== "yes") stop("BOAR didn't open on the phone: open it once by hand, then run this again");
    }
    // adb creates the folder as its own user, closed to others: open it, or BOAR can't list, read or delete the files.
    if (!adb(serial, ["shell", `mkdir -p ${dir} && chmod 777 ${dir} && rm -f ${dir}/import.json ${dir}/status.json`]).ok) stop(`can't write ${dir} on the phone`);
    for (const s of sends) {
      console.log(`  ${s.name} (${gb(s.size)})`);
      if (!adb(serial, ["push", s.local, `${dir}/${s.name}`], { inherit: true }).ok) stop(`sending ${s.name} failed; run again to resume`);
      const size = Number(shell(serial, `stat -c %s ${dir}/${s.name}`));
      if (size !== s.size) stop(`${s.name} is ${size} bytes on the phone, expected ${s.size}`);
    }
    const manifest = path.join(WORK, "import.json");
    mkdirSync(WORK, { recursive: true });
    const transfer = randomUUID();
    writeFileSync(manifest, JSON.stringify(manifestFor({ language, active, customs: picked.customs, sends, transfer }), null, 2));
    if (!adb(serial, ["push", manifest, `${dir}/import.json`]).ok) stop("sending import.json failed");

    // 9. Start BOAR and follow it
    console.log(bold("\nBOAR takes them in"));
    // BOAR looks for the files when it starts or comes back to the front. Already open (on setup, say), opening it again
    // doesn't bring it back, so it goes to the home screen first.
    if (shell(serial, `pidof ${pkg}`).trim()) { adb(serial, ["shell", "input keyevent KEYCODE_HOME"]); await new Promise((r) => setTimeout(r, 1500)); }
    adb(serial, ["shell", `monkey -p ${pkg} -c android.intent.category.LAUNCHER 1`]);
    console.log("  BOAR is open on the phone, moving the files in. Keep the phone unlocked and plugged in.");
    const started = Date.now();
    let last = "", lastAt = null, moved = Date.now(), ticks = 0, heard = false;
    for (;;) {
      await new Promise((r) => setTimeout(r, 3000));
      if (++ticks % 10 === 0) adb(serial, ["shell", "input keyevent KEYCODE_WAKEUP"]); // every 30 s: a locked phone slows BOAR down
      let st = null;
      try { st = ownStatus(JSON.parse(shell(serial, `cat ${dir}/status.json 2>/dev/null`) || "null"), transfer); } catch { /* being written */ }
      // 2 minutes to hear from BOAR at all; after that a sample read mid-write is only a missed beat (CodeRabbit).
      if (!st) {
        if (!heard && Date.now() - started > 120000) stop("BOAR didn't start the import. On the phone, go to the home screen and open BOAR again; the files are there and it takes them in when it opens.");
        if (heard && Date.now() - moved > 600000) stop("BOAR has reported nothing for 10 minutes. Look at the phone: if BOAR closed, open it again and it goes on; or run this again.");
        continue;
      }
      heard = true;
      const line = st.state === "copying" ? `  copying ${st.file}: ${gb(st.done)} of ${gb(st.total)}` : `  ${st.state}`;
      if (line !== last) { console.log(line); last = line; }
      if (st.at !== lastAt) { lastAt = st.at; moved = Date.now(); }
      else if (Date.now() - moved > 600000) stop("BOAR has reported nothing for 10 minutes. Look at the phone: if BOAR closed, open it again and it goes on; or run this again.");
      if (st.state === "done") break;
      if (st.state === "failed") stop(`BOAR stopped: ${st.error ?? "see the phone"}. Run this again to send the files again.`);
      // Some files were left out: BOAR opens with the rest, but this setup isn't what was picked.
      if (st.state === "partial") stop(`BOAR took in the rest but left out: ${Object.entries(st.leftOut ?? {}).map(([f, why]) => `${f} (${why})`).join(", ")}. Run this again to send them.`);
    }
    console.log(bold("\nDone.") + ` BOAR on ${model} has everything it needs. You can turn on airplane mode: it won't ask for the internet.`);

    // 10. The downloads stay for another phone unless the user says otherwise (never with --yes)
    const cached = sends.filter((s) => !s.file && existsSync(s.local));
    if (cached.length) {
      const size = cached.reduce((t, s) => t + s.size, 0);
      if (await yesNo(`Delete the ${gb(size)} downloaded on this computer? Keep them to set up another phone without downloading again.`, false)) {
        for (const s of cached) rmSync(s.local);
        console.log("  deleted");
      } else console.log(`  kept in ${DOWNLOADS}`);
    }
  } finally { rl?.close(); }
}

/** What to do about a failed `adb install`, in words. */
export function installHelp(text) {
  if (/UPDATE_INCOMPATIBLE/.test(text)) return "a BOAR signed with another key is installed. Build it here instead: it installs beside it, as a second BOAR (team.sopa.boar.custom).";
  if (/USER_RESTRICTED|canceled by user/i.test(text)) return [
    "the phone refused the install.",
    "  - Watch the phone while it installs: it may ask \"Install via USB?\" for a few seconds. Tap Install.",
    "  - Xiaomi, Redmi, POCO: Settings → Additional settings → Developer options → turn on \"Install via USB\"",
    "    (it may ask you to sign in to a Mi account), and \"USB debugging (Security settings)\".",
    "  Then run this again: the APK is already built.",
  ].join("\n");
  if (/INSUFFICIENT_STORAGE/.test(text)) return "the phone is out of space for the APK. Free some space and run this again.";
  return `install failed: ${text.trim()}`;
}

function installApk(serial, apk, expected = null) {
  if (!existsSync(apk)) stop(`${apk}: no such file`);
  console.log(`  installing ${path.basename(apk)}…`);
  const before = new Map(installedPackages(serial).map((p) => [p.pkg, p.version]));
  const r = adb(serial, ["install", "-r", apk]);
  if (!r.ok) stop(installHelp(r.err + r.out));
  // The app it installed: the one that's new, or else the one whose version changed.
  const after = installedPackages(serial);
  // The one it built, or else the one that's new, or the one whose version changed (a reinstall of the same version
  // changes nothing: then only the build knows).
  const pkg = (expected && after.some((p) => p.pkg === expected) ? expected : null)
    ?? after.find((p) => !before.has(p.pkg))?.pkg ?? after.find((p) => before.get(p.pkg) !== p.version)?.pkg;
  if (!pkg) stop("installed, but this script can't tell which BOAR it is: run again with --package <id>, or pick the BOAR already there");
  console.log(`  installed ${pkg}`);
  return pkg;
}

/** Java's major version from `java -version` output ("17.0.14", "1.8.0", "25.0.5.1"). */
export function javaMajor(text) {
  const m = text.match(/version "(\d+)(?:\.(\d+))?/);
  if (!m) return null;
  return m[1] === "1" ? Number(m[2]) : Number(m[1]);
}

/** A JDK 17 for Gradle (BOAR builds with 17; newer ones fail): JAVA_HOME if it is 17, else one in the usual places. */
function findJdk17() {
  const major = (home) => javaMajor(spawnSync(path.join(home, "bin", "java"), ["-version"], { encoding: "utf8" }).stderr ?? "");
  // Homebrew's openjdk@17 stays in its opt folder unless linked (CodeRabbit).
  const brew = ["/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home", "/usr/local/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"];
  const homes = [process.env.JAVA_HOME, ...brew, ...["/usr/lib/jvm", "/Library/Java/JavaVirtualMachines", path.join(process.env.HOME ?? "", "jdk")]
    .flatMap((d) => { try { return readdirSync(d).map((n) => path.join(d, n, process.platform === "darwin" ? "Contents/Home" : "")); } catch { return []; } })]
    .filter(Boolean);
  return homes.find((h) => existsSync(path.join(h, "bin", "java")) && major(h) === 17) ?? null;
}

/** Builds the release APK from this checkout (signed with your key in ~/.gradle/gradle.properties, else the debug key). */
function buildAndInstall(serial, suffix) {
  if (process.platform === "win32") stop("building BOAR from source isn't supported on Windows: install the release APK (choice 2) instead");
  console.log(suffix ? "  A BOAR is already installed, so this one installs beside it as a second BOAR (team.sopa.boar.custom)." : "  Building BOAR (team.sopa.boar).");
  console.log("  This takes several minutes the first time.");
  if (!existsSync(path.join(AN, "engine/src/main/cpp/llama.cpp/CMakeLists.txt"))) stop("the git submodules are missing: run git submodule update --init, then try again");
  const jdk = findJdk17();
  if (!jdk) stop("building BOAR needs JDK 17 (newer ones fail). Install it (Fedora: sudo dnf install java-17-openjdk-devel; macOS: brew install openjdk@17) or set JAVA_HOME to one, then try again");
  console.log(`  using JDK 17 at ${jdk}`);
  const g = spawnSync("./gradlew", ["-q", ":app:assembleRelease", "-Pboar.experimentalFeatures=true", ...(suffix ? [`-Pboar.appIdSuffix=${suffix}`] : [])],
    { cwd: AN, stdio: "inherit", env: { ...process.env, JAVA_HOME: jdk } });
  spawnSync("./gradlew", ["--stop", "-q"], { cwd: AN, stdio: "ignore", env: { ...process.env, JAVA_HOME: jdk } });
  if (g.status !== 0) stop("the build failed");
  const outDir = path.join(AN, "app/build/outputs/apk/release");
  const apk = spawnSync("sh", ["-c", `ls -t "${outDir}"/*.apk | head -1`], { encoding: "utf8" }).stdout.trim();
  if (!apk) stop(`no APK in ${outDir}`);
  return installApk(serial, apk, "team.sopa.boar" + suffix);
}

function printList(cat) {
  const row = (m, extra = "") => console.log(`  ${m.id.padEnd(36)} ${gb(m.sizeBytes).padStart(9)}  ${m.displayName || m.label}${extra}`);
  console.log("Answer models (--model):"); cat.llms.forEach((m) => row(m));
  console.log("\nKnowledge packs (--pack):"); cat.packs.forEach((m) => row(m, ` [${m.language ?? "en"}]`));
  console.log("\nSearch model, always sent:"); cat.search.forEach((m) => row(m));
  console.log("\nYour own model: --model-file <file.gguf> or --hf <Hugging Face link to a .gguf>");
}

// Real paths on both sides: a checkout under a symlink otherwise runs nothing (CodeRabbit).
const realOr = (p) => { try { return realpathSync(p); } catch { return path.resolve(p); } };
if (process.argv[1] && realOr(fileURLToPath(import.meta.url)) === realOr(process.argv[1])) {
  main().catch((e) => { console.error("\n" + (e instanceof Stop ? "Stopped: " : "error: ") + e.message); process.exit(1); });
}
