#!/usr/bin/env node
// Connects to the newest bridge lockfile and prints every notification frame with a
// timestamp. Usage: node scripts/watch-bridge.mjs   (Ctrl+C to stop)
import { readdirSync, readFileSync, statSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

const dir = join(homedir(), ".pi", "ide");
let lockPath = null, newest = -1;
for (const f of readdirSync(dir)) {
  if (!f.endsWith(".lock")) continue;
  const p = join(dir, f); const m = statSync(p).mtimeMs;
  if (m > newest) { newest = m; lockPath = p; }
}
if (!lockPath) { console.error("no lockfile in " + dir); process.exit(1); }
const lock = JSON.parse(readFileSync(lockPath, "utf8"));
const port = Number(lockPath.split(/[\\/]/).pop().replace(".lock", ""));
const url = `ws://127.0.0.1:${port}/pi-ide?token=${lock.authToken}`;
console.log(`[watch] connecting to ${url.replace(/token=.*/, "token=…")}`);

const ws = new WebSocket(url);
ws.addEventListener("open", () => {
  console.log("[watch] connected");
  ws.send(JSON.stringify({ jsonrpc: "2.0", method: "ide_connected", params: { pid: process.pid } }));
});
ws.addEventListener("message", (ev) => {
  const ts = new Date().toISOString().slice(11, 23);
  let m; try { m = JSON.parse(ev.data); } catch { return; }
  if (m.method) console.log(`${ts}  ${m.method}  ${JSON.stringify(m.params)}`);
  else console.log(`${ts}  [response id=${m.id}] ${JSON.stringify(m.result ?? m.error)}`);
});
ws.addEventListener("close", (ev) => { console.log(`[watch] closed code=${ev.code}`); process.exit(0); });
ws.addEventListener("error", () => console.error("[watch] ws error"));