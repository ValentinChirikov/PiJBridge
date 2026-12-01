// Mirrors the Kotlin PathUtil rules (drive-letter lowercase, boundary containment).
const DRIVE = /^[A-Za-z]:\//;
const ABSOLUTE = /^([A-Za-z]:\/|\/)/;
const isWindows = process.platform === "win32";

export function normalizePath(p: string): string {
  let s = p.replace(/\\/g, "/");
  if (DRIVE.test(s)) s = s[0].toLowerCase() + s.slice(1);
  while (s.length > 1 && s.endsWith("/")) s = s.slice(0, -1);
  return s;
}

function fold(p: string): string {
  return isWindows ? p.toLowerCase() : p;
}

export function isInsideWorkspace(file: string, folders: string[]): boolean {
  const f = fold(normalizePath(file));
  if (!ABSOLUTE.test(f)) return false;
  for (const folder of folders) {
    const dir = fold(normalizePath(folder));
    if (!ABSOLUTE.test(dir)) continue;
    if (f.length > dir.length + 1 && f.startsWith(dir) && f[dir.length] === "/") return true;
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
  return best === null ? norm : norm.slice(best.length + 1);
}