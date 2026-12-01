#!/usr/bin/env node
// Review Focus 5: two clients open openDiff with the SAME request id (both start at 1).
// Cancelling one must NOT close the other's tab / abandon the other's request.
// Assertion: after A cancels id:1, B's id:1 is still pending (B receives NO response).
// If the tab registry were keyed by request id alone, A's cancel would close B's tab,
// B's fileClosed listener would fire, and B would receive a DIFF_REJECTED response.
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
if (!lockPath) { console.error("no lockfile"); process.exit(1); }
const lock = JSON.parse(readFileSync(lockPath, "utf8"));
const port = Number(lockPath.split(/[\\/]/).pop().replace(".lock", ""));
const url = `ws://127.0.0.1:${port}/pi-ide?token=${lock.authToken}`;

const file = process.argv[2] || "F:/DevCloud/Projects/pi-bridge-smoke/src/Main.kt";
const diffParams = {
  old_file_path: file, new_file_path: file,
  new_file_contents: "fun main() {\n    println(\"two-client\")\n}\n",
  tab_name: "edit: " + file, writeOnApply: false,
};
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function connect(name) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(url);
    const state = { name, ws, responses: [], notifications: [] };
    ws.addEventListener("open", () => {
      ws.send(JSON.stringify({ jsonrpc: "2.0", method: "ide_connected", params: { pid: process.pid } }));
      resolve(state);
    });
    ws.addEventListener("message", (ev) => {
      const m = JSON.parse(ev.data);
      if (m.id !== undefined) state.responses.push(m);
      else if (m.method) state.notifications.push(m);
    });
    ws.addEventListener("error", (e) => reject(new Error(name + " ws error")));
  });
}
const sendReq = (s, id, method, params) =>
  s.ws.send(JSON.stringify({ jsonrpc: "2.0", id, method, params }));
const sendNotif = (s, method, params) =>
  s.ws.send(JSON.stringify({ jsonrpc: "2.0", method, params }));

const A = await connect("A");
const B = await connect("B");
// Both use request id 1 — the per-client counter collision the registry must survive.
sendReq(A, 1, "openDiff", diffParams);
sendReq(B, 1, "openDiff", diffParams);
await sleep(2000); // let both diff tabs open

sendNotif(A, "diff_cancel", { id: 1 });
await sleep(2000); // give a (buggy) shared-key cancel time to close B's tab

const aGotResponse = A.responses.some((r) => r.id === 1);
const bGotResponse = B.responses.some((r) => r.id === 1);
console.log(`A responses for id=1: ${A.responses.filter((r) => r.id === 1).length} (expect 0)`);
console.log(`B responses for id=1: ${B.responses.filter((r) => r.id === 1).length} (expect 0 — B must still be pending)`);

// Cleanup: B cancels its own diff.
sendNotif(B, "diff_cancel", { id: 1 });
await sleep(800);
A.ws.close(); B.ws.close();

if (!aGotResponse && !bGotResponse) {
  console.log("PASS: A's cancel did not abandon B's request (per-client isolation holds)");
  process.exit(0);
} else {
  console.log("FAIL: cancel leaked across clients");
  process.exit(1);
}