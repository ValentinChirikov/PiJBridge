// Mirrors the Kotlin PathUtil rules (drive-letter lowercase, boundary containment).
import { homedir } from "node:os";
import { fileURLToPath } from "node:url";

const DRIVE = /^[A-Za-z]:\//;
const ABSOLUTE = /^([A-Za-z]:\/|\/)/;
const isWindows = process.platform === "win32";
const UNICODE_SPACES = /[\u00A0\u2000-\u200A\u202F\u205F\u3000]/g;

/** pi's normalizeWindowsShellPath: Git Bash / MSYS / Cygwin / WSL drive forms -> native. */
function normalizeWindowsShellPath(p: string): string {
  if (!p.startsWith("/") || p.startsWith("//") || p.includes("\\")) return p;
  const m = p.match(/^\/(?:mnt\/|cygdrive\/)?([a-z])(?:\/(.*))?$/i);
  if (!m) return p;
  const suffix = m[2]?.replaceAll("/", "\\");
  return `${m[1].toUpperCase()}:\\${suffix ?? ""}`;
}

/** pi's normalizePath(input, {normalizeUnicodeSpaces, stripAtPrefix}) + tilde + file:// —
 * the edit/write tools resolve inputs through exactly this before touching disk. */
function expandLikePi(p: string): string {
  let s = p.replace(UNICODE_SPACES, " ");
  if (s.startsWith("@")) s = s.slice(1);
  if (isWindows) s = normalizeWindowsShellPath(s);
  const home = homedir();
  if (s === "~") return home;
  if (s.startsWith("~/") || (isWindows && s.startsWith("~\\"))) {
    return home.replace(/[\\/]+$/, "") + "/" + s.slice(2);
  }
  if (/^file:\/\//.test(s)) {
    try { return fileURLToPath(s); } catch { /* keep raw */ }
  }
  return s;
}

function isRoot(s: string): boolean {
  return s === "/" || /^[A-Za-z]:\/$/.test(s);
}

export function normalizePath(p: string): string {
  let s = p.replace(/\\/g, "/");
  if (DRIVE.test(s)) s = s[0].toLowerCase() + s.slice(1);
  // Preserve root separators ("c:/", "/") so drive-root workspaces stay absolute.
  while (s.length > 1 && s.endsWith("/") && !isRoot(s)) s = s.slice(0, -1);
  return s;
}

/** Resolve a tool path against cwd exactly like pi's resolveToCwd (unicode spaces, @-prefix,
 * MSYS drives, ~, file://, UNC, drive-less absolutes), then lexically canonicalize `.`/`..`
 * segments, so containment checks and disk access see the same target pi will write. */
export function resolvePath(p: string, cwd: string): string {
  let s = expandLikePi(p).replace(/\\/g, "/");
  const c = cwd.replace(/\\/g, "/");
  // win32: drive-less absolute ("/proj/x") resolves against the cwd's drive, like path.resolve.
  if (isWindows && s.startsWith("/") && !s.startsWith("//")) {
    const cwdDrive = c.match(/^[A-Za-z]:/);
    if (cwdDrive) s = cwdDrive[0] + s;
  }
  if (!ABSOLUTE.test(s)) s = c.replace(/\/+$/, "") + "/" + s;
  const drive = s.match(/^[A-Za-z]:\//);
  const root = drive ? drive[0] : s.startsWith("//") ? "//" : s.startsWith("/") ? "/" : "";
  const out: string[] = [];
  for (const seg of s.slice(root.length).split("/")) {
    if (seg === "" || seg === ".") continue;
    if (seg === "..") { out.pop(); continue; } // clamped at root
    out.push(seg);
  }
  let result = root + out.join("/");
  if (drive) result = result[0].toLowerCase() + result.slice(1);
  return result === "" ? "/" : result;
}

function fold(p: string): string {
  return isWindows ? p.toLowerCase() : p;
}

/** Case-folded comparison key for per-file maps (Windows paths are case-insensitive). */
export function pathKey(p: string): string {
  return fold(p);
}

export function isInsideWorkspace(file: string, folders: string[]): boolean {
  const f = fold(normalizePath(file));
  if (!ABSOLUTE.test(f)) return false;
  for (const folder of folders) {
    const dir = fold(normalizePath(folder));
    if (!ABSOLUTE.test(dir)) continue;
    if (dir.endsWith("/")) {
      if (f.length > dir.length && f.startsWith(dir)) return true; // root folder
    } else if (f.length > dir.length + 1 && f.startsWith(dir) && f[dir.length] === "/") return true;
  }
  return false;
}

/** Relative to the longest matching workspace folder; normalized path if none match. */
export function workspaceRelative(file: string, folders: string[]): string {
  const norm = normalizePath(file);
  let best: string | null = null;
  for (const folder of folders) {
    const dir = normalizePath(folder);
    if (isInsideWorkspace(norm, [dir]) && (best === null || dir.length > best.length)) best = dir;
  }
  return best === null ? norm : norm.slice(best.endsWith("/") ? best.length : best.length + 1);
}