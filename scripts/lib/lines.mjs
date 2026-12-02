// Newline-delimited records from a stream, split on "\n" only. node:readline
// also ends lines at "\r", U+2028 and U+2029, which OpenStreetMap text (and
// JSON.stringify output, which leaves U+2028 unescaped) can contain inside a
// JSON string: a record would be cut in two.
import { spawn } from "node:child_process";
import { createReadStream } from "node:fs";
import { createInterface } from "node:readline";
import { StringDecoder } from "node:string_decoder";
import { createGunzip } from "node:zlib";

/** Lines of `stream` (a trailing "\r" is dropped, empty lines skipped). */
export async function* lines(stream) {
  const decoder = new StringDecoder("utf8");
  let rest = "";
  for await (const chunk of stream) {
    const parts = (rest + (typeof chunk === "string" ? chunk : decoder.write(chunk))).split("\n");
    rest = parts.pop();
    for (const p of parts) if (p) yield p.endsWith("\r") ? p.slice(0, -1) : p;
  }
  rest += decoder.end();
  if (rest) yield rest.endsWith("\r") ? rest.slice(0, -1) : rest;
}

/**
 * Lines of a command's output (readline's), then a throw when it exits with an error: bzcat on a truncated .bz2 ends
 * its output normally and only its exit code says the file was cut.
 */
export async function* commandLines(cmd, args) {
  const child = spawn(cmd, args, { stdio: ["ignore", "pipe", "inherit"] });
  const exited = new Promise((ok, fail) => {
    child.on("error", fail);
    child.on("close", (code, signal) => (code === 0 ? ok() : fail(new Error(`${cmd} ${args.join(" ")} exited ${code ?? signal}`))));
  });
  exited.catch(() => {}); // awaited below; not an unhandled rejection meanwhile
  try {
    yield* createInterface({ input: child.stdout, crlfDelay: Infinity });
    await exited;
  } finally {
    if (child.exitCode === null) child.kill();
  }
}

/** Lines of a .bz2 (through bzcat) or .gz file; a read error, a cut file or a bzcat error fails the loop. */
export function fileLines(path) {
  if (path.endsWith(".bz2")) return commandLines("bzcat", [path]);
  const gz = createGunzip();
  createReadStream(path).on("error", (e) => gz.destroy(e)).pipe(gz);
  return createInterface({ input: gz, crlfDelay: Infinity });
}
