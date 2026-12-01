#!/usr/bin/env node
// Smoke client for the Pi IDE Bridge. Node >= 22 (global WebSocket, zero deps).
// Usage: node scripts/smoke-bridge.mjs <method> ['<paramsJson>'] [--cancel-after <ms>]
// Picks the NEWEST ~/.pi/ide/*.lock (smoke tooling only — the extension never scans).
import { readdirSync, readFileSync, statSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

const args = process.argv.slice(2);
let cancelAfter = null;
const cancelIdx = args.indexOf("--cancel-after");
if (cancelIdx >= 0) {
  cancelAfter = Number(args[cancelIdx + 1]);
  args.splice(cancelIdx, 2);
}
const method = args[0];
const params = args[1] ? JSON.parse(args[1]) : {};
if (!method) {
  console.error("usage: smoke-bridge.mjs <method> ['<paramsJson>'] [--cancel-after <ms>]");
  process.exit(2);
}

const dir = join(homedir(), ".pi", "ide");
let lockPath = null;
let newest = -1;
try {
  for (const f of readdirSync(dir)) {
    if (!f.endsWith(".lock")) continue;
    const p = join(dir, f);
    const m = statSync(p).mtimeMs;
    if (m > newest) { newest = m; lockPath = p; }
  }
} catch { /* dir missing */ }
if (!lockPath) {
  console.error("no lockfile found in " + dir + " — is the sandbox IDE running with a project open?");
  process.exit(1);
}
const lock = JSON.parse(readFileSync(lockPath, "utf8"));
const port = Number(lockPath.split(/[\\/]/).pop().replace(".lock", ""));
const url = `ws://127.0.0.1:${port}/pi-ide?token=${lock.authToken}`;

const ws = new WebSocket(url);
const requestId = 1;
let done = false;
const finish = (code) => { if (!done) { done = true; try { ws.close(); } catch {} process.exit(code); } };

ws.addEventListener("open", () => {
  ws.send(JSON.stringify({ jsonrpc: "2.0", method: "ide_connected", params: { pid: process.pid } }));
  ws.send(JSON.stringify({ jsonrpc: "2.0", id: requestId, method, params }));
  if (cancelAfter != null) {
    setTimeout(() => {
      console.error(`[smoke] sending diff_cancel for id=${requestId} after ${cancelAfter}ms`);
      ws.send(JSON.stringify({ jsonrpc: "2.0", method: "diff_cancel", params: { id: requestId } }));
      // Give the IDE a moment to close the tab, then exit without waiting for a response.
      setTimeout(() => finish(0), 500);
    }, cancelAfter);
  }
});
ws.addEventListener("message", (ev) => {
  let msg;
  try { msg = JSON.parse(ev.data); } catch { return; }
  if (msg.id === requestId) {
    console.log(JSON.stringify(msg, null, 2));
    finish(msg.error ? 1 : 0);
  } else if (msg.method) {
    console.error(`[notification] ${msg.method} ${JSON.stringify(msg.params)}`);
  }
});
ws.addEventListener("close", (ev) => {
  if (!done) { console.error(`[smoke] closed code=${ev.code} reason=${ev.reason}`); finish(1); }
});
ws.addEventListener("error", (ev) => {
  console.error("[smoke] ws error", ev.message ?? "");
});
setTimeout(() => { console.error("[smoke] timeout"); finish(1); }, 120000);