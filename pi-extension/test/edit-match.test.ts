import { test } from "node:test";
import assert from "node:assert/strict";
import { previewEdits } from "../src/edit-match.ts";

// Expected values derived from pi 1.7.0 edit-diff.js applyEditsToNormalizedContent:
// all edits match the ORIGINAL snapshot; fuzzy fallback runs entirely in normalized
// space; fuzzy results widen to whole lines preserving untouched original bytes.

test("chained edits (a→b, b→c) return null — pi matches against the original", () => {
  assert.equal(previewEdits("a", [{ oldText: "a", newText: "b" }, { oldText: "b", newText: "c" }]), null);
});

test("overlapping edits return null", () => {
  assert.equal(previewEdits("abc", [{ oldText: "ab", newText: "x" }, { oldText: "bc", newText: "y" }]), null);
});

test("duplicate occurrence returns null", () => {
  assert.equal(previewEdits("a a", [{ oldText: "a", newText: "x" }]), null);
});

test("duplicate counted in fuzzy space even when exact match exists", () => {
  // pi: exact indexOf succeeds, but countOccurrences runs on fuzzy-normalized content
  assert.equal(previewEdits("foo \nfoo", [{ oldText: "foo", newText: "x" }]), null);
});

test("disjoint multi-edit applies against the original with stable offsets", () => {
  assert.equal(previewEdits("a b c", [{ oldText: "a", newText: "x" }, { oldText: "c", newText: "z" }]), "x b z");
  assert.equal(previewEdits("abc", [{ oldText: "c", newText: "z" }, { oldText: "a", newText: "x" }]), "xbz");
});

test("no-change edit returns null", () => {
  assert.equal(previewEdits("a", [{ oldText: "a", newText: "a" }]), null);
});

test("empty oldText returns null", () => {
  assert.equal(previewEdits("a", [{ oldText: "", newText: "x" }]), null);
});

test("absent oldText returns null", () => {
  assert.equal(previewEdits("abc", [{ oldText: "zzz", newText: "x" }]), null);
});

// ---- fuzzy categories: each must produce pi's native result ----

test("fuzzy: trailing whitespace", () => {
  assert.equal(previewEdits("foo   \nbar", [{ oldText: "foo\nbar", newText: "baz\nqux" }]), "baz\nqux");
});

test("fuzzy: untouched lines keep their original trailing whitespace", () => {
  assert.equal(
    previewEdits("keep  \nfoo   \nbar", [{ oldText: "foo\nbar", newText: "baz\nqux" }]),
    "keep  \nbaz\nqux",
  );
});

test("fuzzy: smart quotes", () => {
  assert.equal(previewEdits("say \u201Chi\u201D", [{ oldText: 'say "hi"', newText: 'say "bye"' }]), 'say "bye"');
  assert.equal(previewEdits("it\u2019s", [{ oldText: "it's", newText: "it is" }]), "it is");
});

test("fuzzy: unicode dashes", () => {
  assert.equal(previewEdits("a\u2013b", [{ oldText: "a-b", newText: "x" }]), "x");
  assert.equal(previewEdits("a\u2014b", [{ oldText: "a-b", newText: "x" }]), "x");
  assert.equal(previewEdits("a\u2212b", [{ oldText: "a-b", newText: "x" }]), "x");
});

test("fuzzy: special spaces", () => {
  assert.equal(previewEdits("a\u00A0b", [{ oldText: "a b", newText: "x" }]), "x");
  assert.equal(previewEdits("a\u3000b", [{ oldText: "a b", newText: "x" }]), "x");
});

test("fuzzy: NFKC normalization (ligature)", () => {
  assert.equal(previewEdits("\uFB01le", [{ oldText: "file", newText: "x" }]), "x");
});

test("mixed exact + fuzzy edits all match in fuzzy space", () => {
  assert.equal(
    previewEdits("a\u2013b\nc", [{ oldText: "a-b", newText: "x" }, { oldText: "c", newText: "y" }]),
    "x\ny",
  );
});

test("fuzzy partial-line match widens to whole lines", () => {
  // oldText covers only part of a line; pi rewrites the whole touched line(s)
  assert.equal(previewEdits("pre a\u2013b post", [{ oldText: "a-b", newText: "x" }]), "pre x post");
});

test("CRLF and lone CR are normalized like pi", () => {
  assert.equal(previewEdits("a\r\nb", [{ oldText: "a\nb", newText: "x" }]), "x");
  assert.equal(previewEdits("a\rb", [{ oldText: "a\nb", newText: "x" }]), "x");
});