import { readFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

export interface IdeInfo {
  port: number;
  authToken: string;
  workspaceFolders: string[];
  ideName: string;
}

/**
 * Env-only discovery: PI_IDE_PORT names the port; read ~/.pi/ide/<port>.lock for the
 * token + workspaceFolders. NO scanning, NO cwd matching. Null when absent/unparseable
 * or the lockfile is missing/corrupt.
 */
export function discover(env: NodeJS.ProcessEnv = process.env, home: string = homedir()): IdeInfo | null {
  const raw = env.PI_IDE_PORT;
  if (!raw) return null;
  const port = Number(raw);
  if (!Number.isInteger(port) || port <= 0 || port > 65535) return null;

  const lockPath = join(home, ".pi", "ide", `${port}.lock`);
  let data: Record<string, unknown>;
  try {
    data = JSON.parse(readFileSync(lockPath, "utf8")) as Record<string, unknown>;
  } catch {
    return null;
  }
  if (typeof data.authToken !== "string" || !Array.isArray(data.workspaceFolders)) return null;
  return {
    port,
    authToken: data.authToken,
    workspaceFolders: data.workspaceFolders as string[],
    ideName: typeof data.ideName === "string" ? data.ideName : "IDE",
  };
}