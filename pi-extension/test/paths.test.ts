import { test } from "node:test";
import assert from "node:assert/strict";
import { normalizePath, isInsideWorkspace, workspaceRelative, resolvePath } from "../src/paths.ts";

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

// ---- Task 1: cwd resolution, dot segments, drive roots (tofix #1, #23) ----

test("resolvePath joins relative paths onto cwd", () => {
  assert.equal(resolvePath("src/a.ts", "F:/proj"), "f:/proj/src/a.ts");
  assert.equal(resolvePath("a.ts", "F:\\proj\\"), "f:/proj/a.ts");
  assert.equal(resolvePath("./a.ts", "/home/p"), "/home/p/a.ts");
});

test("resolvePath canonicalizes dot segments in absolute paths", () => {
  assert.equal(resolvePath("f:/proj/../proj/a.ts", "F:/elsewhere"), "f:/proj/a.ts");
  assert.equal(resolvePath("f:/proj/./sub/../a.ts", "F:/elsewhere"), "f:/proj/a.ts");
});

test("resolvePath canonicalizes dot segments in relative paths", () => {
  assert.equal(resolvePath("../outside/x", "F:/proj"), "f:/outside/x");
  assert.equal(resolvePath("sub/../a.ts", "F:/proj"), "f:/proj/a.ts");
});

test("resolvePath clamps .. at the root", () => {
  assert.equal(resolvePath("../../x", "F:/"), "f:/x");
  assert.equal(resolvePath("../../x", "/"), "/x");
});

test("normalizePath preserves drive roots and posix root", () => {
  assert.equal(normalizePath("C:\\"), "c:/");
  assert.equal(normalizePath("C:/"), "c:/");
  assert.equal(normalizePath("/"), "/");
});

test("isInsideWorkspace handles drive-root and posix-root folders", () => {
  assert.equal(isInsideWorkspace("c:/x.txt", ["c:/"]), true);
  assert.equal(isInsideWorkspace("c:/sub/x.txt", ["C:\\"]), true);
  assert.equal(isInsideWorkspace("/x.txt", ["/"]), true);
  assert.equal(isInsideWorkspace("c:/", ["c:/"]), false, "root itself is not inside");
  assert.equal(isInsideWorkspace("d:/x.txt", ["c:/"]), false);
});

test("workspaceRelative works with root folders", () => {
  assert.equal(workspaceRelative("c:/x.txt", ["c:/"]), "x.txt");
  assert.equal(workspaceRelative("/a/b.txt", ["/"]), "a/b.txt");
});