import { test } from "node:test";
import assert from "node:assert/strict";
import { normalizePath, isInsideWorkspace, workspaceRelative } from "../src/paths.ts";

const isWindows = process.platform === "win32";

test("normalizePath converts separators, lowercases drive, drops trailing slash", () => {
  assert.equal(normalizePath("F:\\DevCloud\\X\\"), "f:/DevCloud/X");
  assert.equal(normalizePath("f:/DevCloud/X/"), "f:/DevCloud/X");
  assert.equal(normalizePath("F:/DevCloud\\X"), "f:/DevCloud/X");
  assert.equal(normalizePath("/home/user/p/"), "/home/user/p");
});

test("isInsideWorkspace matches folder case-insensitively on windows", () => {
  const inside = isInsideWorkspace("f:/DevCloud/X/a.kt", ["F:/DevCloud/X"]);
  assert.equal(inside, isWindows);
  assert.equal(isInsideWorkspace("f:/DevCloud/X/a.kt", ["f:/DevCloud/X"]), true);
});

test("isInsideWorkspace requires path boundary, not string prefix", () => {
  assert.equal(isInsideWorkspace("f:/DevCloud/XY/a.kt", ["f:/DevCloud/X"]), false);
});

test("relative folder entries never match an absolute file", () => {
  assert.equal(isInsideWorkspace("f:/DevCloud/X/a.kt", ["X"]), false);
  assert.equal(isInsideWorkspace("f:/DevCloud/X/a.kt", ["DevCloud/X"]), false);
});

test("file equal to folder is not inside", () => {
  assert.equal(isInsideWorkspace("f:/DevCloud/X", ["f:/DevCloud/X"]), false);
});

test("workspaceRelative uses the longest matching folder", () => {
  const folders = ["f:/DevCloud/X", "f:/DevCloud/X/src"];
  assert.equal(workspaceRelative("f:/DevCloud/X/src/a.kt", folders), "a.kt");
  assert.equal(workspaceRelative("f:/DevCloud/X/other/b.kt", folders), "other/b.kt");
});

test("workspaceRelative falls back to normalized path when no folder matches", () => {
  assert.equal(workspaceRelative("f:/elsewhere/a.kt", ["f:/DevCloud/X"]), "f:/elsewhere/a.kt");
});