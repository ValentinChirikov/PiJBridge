/**
 * Faithful port of pi 1.7.0's edit matching (dist/core/tools/edit-diff.js):
 * every edit matches the ORIGINAL snapshot (exact first, then fuzzy in normalized
 * space), uniqueness is counted in fuzzy space, ranges must not overlap, fuzzy
 * results widen to whole lines so untouched lines keep their original bytes, and
 * replacements apply in reverse order for stable offsets.
 *
 * previewEdits returns null exactly when pi would throw — the interceptor then
 * passes through so pi surfaces its own native error. Keep in sync with pi.
 */

export function normalizeToLF(text: string): string {
  return text.replace(/\r\n/g, "\n").replace(/\r/g, "\n");
}

/** pi's normalizeForFuzzyMatch: NFKC, per-line trimEnd, smart quotes, dashes, spaces. */
export function normalizeForFuzzyMatch(text: string): string {
  return (text
    .normalize("NFKC")
    .split("\n")
    .map((line) => line.trimEnd())
    .join("\n")
    .replace(/[\u2018\u2019\u201A\u201B]/g, "'")
    .replace(/[\u201C\u201D\u201E\u201F]/g, '"')
    .replace(/[\u2010\u2011\u2012\u2013\u2014\u2015\u2212]/g, "-")
    .replace(/[\u00A0\u2002-\u200A\u202F\u205F\u3000]/g, " "));
}

interface Match {
  found: boolean;
  index: number;
  matchLength: number;
  usedFuzzyMatch: boolean;
}

function fuzzyFindText(content: string, oldText: string): Match {
  const exactIndex = content.indexOf(oldText);
  if (exactIndex !== -1) {
    return { found: true, index: exactIndex, matchLength: oldText.length, usedFuzzyMatch: false };
  }
  const fuzzyContent = normalizeForFuzzyMatch(content);
  const fuzzyOldText = normalizeForFuzzyMatch(oldText);
  const fuzzyIndex = fuzzyContent.indexOf(fuzzyOldText);
  if (fuzzyIndex === -1) {
    return { found: false, index: -1, matchLength: 0, usedFuzzyMatch: false };
  }
  return { found: true, index: fuzzyIndex, matchLength: fuzzyOldText.length, usedFuzzyMatch: true };
}

function countOccurrences(content: string, oldText: string): number {
  const fuzzyContent = normalizeForFuzzyMatch(content);
  const fuzzyOldText = normalizeForFuzzyMatch(oldText);
  return fuzzyContent.split(fuzzyOldText).length - 1;
}

interface Replacement {
  editIndex: number;
  matchIndex: number;
  matchLength: number;
  newText: string;
}

function splitLinesWithEndings(content: string): string[] {
  return content.match(/[^\n]*\n|[^\n]+/g) ?? [];
}

function getLineSpans(content: string): { start: number; end: number }[] {
  let offset = 0;
  return splitLinesWithEndings(content).map((line) => {
    const span = { start: offset, end: offset + line.length };
    offset = span.end;
    return span;
  });
}

function getReplacementLineRange(lines: { start: number; end: number }[], replacement: Replacement): { startLine: number; endLine: number } {
  const replacementStart = replacement.matchIndex;
  const replacementEnd = replacement.matchIndex + replacement.matchLength;
  let startLine = -1;
  for (let i = 0; i < lines.length; i++) {
    if (replacementStart >= lines[i].start && replacementStart < lines[i].end) {
      startLine = i;
      break;
    }
  }
  if (startLine === -1) throw new Error("Replacement range is outside the base content.");
  let endLine = startLine;
  while (endLine < lines.length && lines[endLine].end < replacementEnd) endLine++;
  if (endLine >= lines.length) throw new Error("Replacement range is outside the base content.");
  return { startLine, endLine: endLine + 1 };
}

function applyReplacements(content: string, replacements: Replacement[], offset = 0): string {
  let result = content;
  for (let i = replacements.length - 1; i >= 0; i--) {
    const r = replacements[i];
    const matchIndex = r.matchIndex - offset;
    result = result.substring(0, matchIndex) + r.newText + result.substring(matchIndex + r.matchLength);
  }
  return result;
}

function widenReplacementsToLines(originalContent: string, baseContent: string, replacements: Replacement[]): Replacement[] {
  const originalLines = getLineSpans(originalContent);
  const baseLines = getLineSpans(baseContent);
  if (originalLines.length !== baseLines.length) {
    throw new Error("Cannot preserve unchanged lines because the base content has a different line count.");
  }
  const groups: { startLine: number; endLine: number; replacements: Replacement[] }[] = [];
  const sorted = [...replacements].sort((a, b) => a.matchIndex - b.matchIndex);
  for (const replacement of sorted) {
    const range = getReplacementLineRange(baseLines, replacement);
    const current = groups[groups.length - 1];
    if (current && range.startLine < current.endLine) {
      current.endLine = Math.max(current.endLine, range.endLine);
      current.replacements.push(replacement);
      continue;
    }
    groups.push({ ...range, replacements: [replacement] });
  }
  return groups.map((group, i) => {
    const groupStartOffset = baseLines[group.startLine].start;
    const groupEndOffset = baseLines[group.endLine - 1].end;
    const originalStart = originalLines[group.startLine].start;
    return {
      editIndex: i,
      matchIndex: originalStart,
      matchLength: originalLines[group.endLine - 1].end - originalStart,
      newText: applyReplacements(baseContent.slice(groupStartOffset, groupEndOffset), group.replacements, groupStartOffset),
    };
  });
}

/**
 * Preview the content pi's native edit tool would produce, or null when pi would
 * reject the edits (not found / duplicate / overlap / empty oldText / no change).
 */
export function previewEdits(originalContent: string, edits: { oldText: string; newText: string }[]): string | null {
  try {
    const normalizedContent = normalizeToLF(originalContent);
    const normalizedEdits = edits.map((e) => ({ oldText: normalizeToLF(e.oldText), newText: normalizeToLF(e.newText) }));
    if (normalizedEdits.some((e) => e.oldText.length === 0)) return null;

    const initialMatches = normalizedEdits.map((e) => fuzzyFindText(normalizedContent, e.oldText));
    const usedFuzzyMatch = initialMatches.some((m) => m.usedFuzzyMatch);
    const base = usedFuzzyMatch ? normalizeForFuzzyMatch(normalizedContent) : normalizedContent;

    const matched: Replacement[] = [];
    for (let i = 0; i < normalizedEdits.length; i++) {
      const edit = normalizedEdits[i];
      const m = fuzzyFindText(base, edit.oldText);
      if (!m.found) return null;
      if (countOccurrences(base, edit.oldText) > 1) return null;
      matched.push({ editIndex: i, matchIndex: m.index, matchLength: m.matchLength, newText: edit.newText });
    }
    matched.sort((a, b) => a.matchIndex - b.matchIndex);
    for (let i = 1; i < matched.length; i++) {
      const prev = matched[i - 1];
      const cur = matched[i];
      if (prev.matchIndex + prev.matchLength > cur.matchIndex) return null; // overlap
    }
    const replacements = usedFuzzyMatch ? widenReplacementsToLines(normalizedContent, base, matched) : matched;
    const newContent = applyReplacements(normalizedContent, replacements);
    if (newContent === normalizedContent) return null; // no change
    return newContent;
  } catch {
    return null; // any pi-side throw -> pass through to native error
  }
}