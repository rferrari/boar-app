// A cached download that is never left half-written: the bytes go to "<file>.part" and are renamed to `file` only when
// the transfer finished, so a run stopped or failed midway downloads again instead of reusing a truncated file.
import { execFileSync } from "node:child_process";
import { existsSync, renameSync, rmSync } from "node:fs";

/** Runs `fetchTo(tmpPath)` unless `file` exists, then moves the finished temp file into place. Returns `file`. */
export function downloadOnce(file, fetchTo) {
  if (existsSync(file)) return file;
  const tmp = `${file}.part`;
  rmSync(tmp, { force: true });
  try {
    fetchTo(tmp);
    if (!existsSync(tmp)) throw new Error(`download of ${file} wrote nothing`);
    renameSync(tmp, file);
  } catch (e) {
    rmSync(tmp, { force: true });
    throw e;
  }
  return file;
}

/** curl `url` to `file` (cached, atomically), with extra curl arguments (user agent, retries). */
export function curlOnce(url, file, args = []) {
  return downloadOnce(file, (tmp) => execFileSync("curl", ["-fsSL", "--retry", "5", ...args, "-o", tmp, url]));
}
