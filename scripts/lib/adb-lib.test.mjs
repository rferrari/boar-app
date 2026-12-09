import { describe, it, expect } from "vitest";
import { isDebuggable, isPackageListed, parseAdbDevices, parseSha256sum, selectDevice } from "./adb-lib.mjs";

describe("device selection", () => {
  const out = [
    "List of devices attached",
    "TEST0SERIAL0001\tdevice",
    "emulator-5554\tunauthorized",
    "R58M\toffline",
    "",
  ].join("\n");

  it("parses adb devices output", () => {
    expect(parseAdbDevices(out)).toEqual([
      { serial: "TEST0SERIAL0001", state: "device" },
      { serial: "emulator-5554", state: "unauthorized" },
      { serial: "R58M", state: "offline" },
    ]);
  });

  it("uses the single authorized device", () => {
    expect(selectDevice(parseAdbDevices(out))).toEqual({ serial: "TEST0SERIAL0001" });
  });

  it("explains unauthorized, offline, missing and ambiguous devices", () => {
    expect(selectDevice([{ serial: "A", state: "unauthorized" }]).error).toMatch(/Allow USB debugging/);
    expect(selectDevice([{ serial: "A", state: "offline" }]).error).toMatch(/offline/);
    expect(selectDevice([]).error).toMatch(/no Android device/);
    expect(selectDevice([{ serial: "A", state: "device" }, { serial: "B", state: "device" }]).error).toMatch(/--serial/);
    expect(selectDevice([{ serial: "A", state: "device" }, { serial: "B", state: "device" }], "B")).toEqual({ serial: "B" });
    expect(selectDevice([{ serial: "A", state: "device" }], "Z").error).toMatch(/not connected/);
  });
});

describe("helpers", () => {
  it("detects debuggable, installed packages", () => {
    expect(isDebuggable("    pkgFlags=[ DEBUGGABLE HAS_CODE ALLOW_BACKUP ]")).toBe(true);
    expect(isDebuggable("    pkgFlags=[ HAS_CODE ALLOW_BACKUP ]")).toBe(false);
    expect(isPackageListed("package:team.sopa.boar\n", "team.sopa.boar")).toBe(true);
    expect(isPackageListed("package:team.sopa.boar.other\n", "team.sopa.boar")).toBe(false);
  });
});

describe("sha256sum output", () => {
  // pack:push checks a copy on the phone with the phone's own sha256sum: a 4 GB pack is too big to read back (Dec 8).
  it("takes the hash from toybox's line", () => {
    const h = "23a07b09ceebb4c632ff0fba7b0bd54f49fcec67aadfadb09bdafa32f9ddc473";
    expect(parseSha256sum(`${h}  files/corpus/wiki-all-pt-6000c-r2.sqlite\n`)).toBe(h);
  });
  it("gives null when the phone has no sha256sum or prints something else", () => {
    expect(parseSha256sum("/system/bin/sh: sha256sum: inaccessible or not found\n")).toBeNull();
    expect(parseSha256sum("")).toBeNull();
  });
});
