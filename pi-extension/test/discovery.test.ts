import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { discover } from "../src/discovery.ts";

function tempHome(): string {
  return mkdtempSync(join(tmpdir(), "pi-ide-test-"));
}

function writeLock(home: string, port: number, content: string): void {
  const dir = join(home, ".pi", "ide");
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, `${port}.lock`), content);
}

const validLock = JSON.stringify({
  workspaceFolders: ["f:/DevCloud/X"],
  pid: 1234,
  ideName: "IntelliJ IDEA",
  transport: "ws",
  runningInWindows: true,
  authToken: "tok123",
});

test("discover parses lockfile named by PI_IDE_PORT", () => {
  const home = tempHome();
  try {
    writeLock(home, 4242, validLock);
    const info = discover({ PI_IDE_PORT: "4242" }, home);
    assert.ok(info);
    assert.equal(info.port, 4242);
    assert.equal(info.authToken, "tok123");
    assert.deepEqual(info.workspaceFolders, ["f:/DevCloud/X"]);
    assert.equal(info.ideName, "IntelliJ IDEA");
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("discover returns null without PI_IDE_PORT", () => {
  const home = tempHome();
  try {
    writeLock(home, 4242, validLock);
    assert.equal(discover({}, home), null);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("discover returns null when lockfile missing", () => {
  const home = tempHome();
  try {
    assert.equal(discover({ PI_IDE_PORT: "9999" }, home), null);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("discover returns null on corrupt lockfile JSON", () => {
  const home = tempHome();
  try {
    writeLock(home, 4242, "{not json");
    assert.equal(discover({ PI_IDE_PORT: "4242" }, home), null);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("discover returns null on unparseable port", () => {
  const home = tempHome();
  try {
    assert.equal(discover({ PI_IDE_PORT: "abc" }, home), null);
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});