import { test } from "node:test";
import assert from "node:assert/strict";
import { WebSocketServer, type WebSocket } from "ws";
import type { AddressInfo } from "node:net";
import { mkdtempSync, writeFileSync, readFileSync, existsSync, rmSync, mkdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { BridgeClient } from "../src/client.ts";
import type { IdeInfo } from "../src/discovery.ts";
import { SettingsCache } from "../src/settings.ts";
import { normalizePath } from "../src/paths.ts";
import { setupInterception, detectAutoApproveBuild } from "../src/intercept.ts";

const info = (port: number): IdeInfo => ({ port, authToken: "tok", workspaceFolders: [], ideName: "test" });

function fakePi() {
  const handlers = new Map<string, Function[]>();
  const eventHandlers = new Map<string, Function[]>();
  return {
    on(event: string, h: Function) { if (!handlers.has(event)) handlers.set(event, []); handlers.get(event)!.push(h); },
    async fire(event: string, obj: any, ctx: any): Promise<any[]> {
      return Promise.all((handlers.get(event) ?? []).map((h) => h(obj, ctx)));
    },
    events: {
      on(ch: string, h: Function) { if (!eventHandlers.has(ch)) eventHandlers.set(ch, []); eventHandlers.get(ch)!.push(h); },
    },
    fireEvent(ch: string, payload: any) { for (const h of eventHandlers.get(ch) ?? []) h(payload); },
  };
}

async function makeServer(onMsg: (m: any, ws: WebSocket) => void) {
  const wss = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  await new Promise<void>((r) => wss.once("listening", () => r()));
  const port = (wss.address() as AddressInfo).port;
  const received: any[] = [];
  wss.on("connection", (ws) => ws.on("message", (d) => { const m = JSON.parse(String(d)); received.push(m); onMsg(m, ws); }));
  return { port, received, close: () => new Promise<void>((r) => wss.close(() => r())) };
}

async function connectedClient(port: number): Promise<BridgeClient> {
  const c = new BridgeClient(info(port), { backoffMs: 20 });
  c.connect();
  await new Promise<void>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error("connect timeout")), 3000);
    c.onStateChange((s) => { if (s === "connected") { clearTimeout(t); resolve(); } });
  });
  return c;
}

const reply = (ws: WebSocket, id: number, texts: string[]) =>
  ws.send(JSON.stringify({ jsonrpc: "2.0", id, result: { content: texts.map((t) => ({ type: "text", text: t })), isError: false } }));

// (Pure edit-matching tests live in edit-match.test.ts — previewEdits ports pi's semantics.)

// ---- interception helpers ----

function tempWorkspace() {
  const dir = mkdtempSync(join(tmpdir(), "pi-ide-int-"));
  return { dir, folders: [normalizePath(dir)], cleanup: () => rmSync(dir, { recursive: true, force: true }) };
}

const writeEvent = (path: string, content: string) => ({ toolName: "write", toolCallId: "t1", input: { path, content } });
const editEvent = (path: string, edits: any[]) => ({ toolName: "edit", toolCallId: "t1", input: { path, edits } });

test("auto-approve active (permission-system present) skips the diff entirely", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  let diffSent = false;
  const srv = await makeServer((m) => { if (m.method === "openDiff") diffSent = true; });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    pi.fireEvent("permissions:ready", { sessionId: "s1" });
    pi.fireEvent("permissions:decision", { resolution: "auto_approved", forwarding: null });
    const ev = writeEvent(path, "hello");
    const res = await pi.fire("tool_call", ev, { signal: undefined });
    assert.equal(diffSent, false, "no openDiff when auto-approve adjudicates");
    assert.equal(res.find((r) => r?.block), undefined, "pass-through, no block");
    assert.equal(ev.input.content, "hello", "input untouched");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("judge-chain auto-approve (authorizer_allowed) skips the diff entirely", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  let diffSent = false;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { diffSent = true; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    pi.fireEvent("permissions:ready", { sessionId: "s1" });
    pi.fireEvent("permissions:decision", { resolution: "authorizer_allowed", forwarding: null });
    const ev = writeEvent(path, "hello");
    const res = await pi.fire("tool_call", ev, { signal: undefined });
    assert.equal(diffSent, false, "no openDiff when the judge chain adjudicates");
    assert.equal(res.find((r) => r?.block), undefined);
    assert.equal(ev.input.content, "hello");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("ask mode (user-prompt decision) still opens the diff", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    pi.fireEvent("permissions:ready", { sessionId: "s1" });
    pi.fireEvent("permissions:decision", { resolution: "user_approved" });
    await pi.fire("tool_call", writeEvent(path, "hello"), { signal: undefined });
    assert.ok(captured, "diff still opens in ask mode");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("write new file diffs against empty; single-writer invariant; extension never writes", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "new.kt");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = writeEvent(path, "hello");
    const res = await pi.fire("tool_call", ev, { signal: undefined });
    assert.ok(captured, "openDiff sent");
    assert.equal(captured.writeOnApply, false, "preview mode: pi stays single writer");
    assert.equal(captured.new_file_contents, "hello");
    assert.equal(captured.tab_name, "write: new.kt");
    assert.equal(captured.old_file_path, normalizePath(path));
    assert.equal(ev.input.content, "hello", "no hand-edit -> input untouched");
    assert.equal(res.find((r) => r?.block), undefined, "no block");
    assert.equal(existsSync(path), false, "extension must not write the file");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("edit apply without hand-edit leaves input and disk untouched", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "foo bar");
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const edits = [{ oldText: "foo", newText: "baz" }];
    const ev = editEvent(path, edits);
    const res = await pi.fire("tool_call", ev, { signal: undefined });
    assert.deepEqual(ev.input.edits, edits, "input unchanged");
    assert.equal(res.find((r) => r?.block), undefined);
    assert.equal(readFileSync(path, "utf8"), "foo bar", "disk unchanged");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("write apply WITH hand-edit replaces input.content", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "old");
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") reply(sock, m.id, ["FILE_SAVED", "hand-edited"]); });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = writeEvent(path, "proposed");
    await pi.fire("tool_call", ev, { signal: undefined });
    assert.equal(ev.input.content, "hand-edited");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("edit apply WITH hand-edit becomes whole-file replace", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "original content");
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") reply(sock, m.id, ["FILE_SAVED", "hand-edited whole"]); });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = editEvent(path, [{ oldText: "original", newText: "changed" }]);
    await pi.fire("tool_call", ev, { signal: undefined });
    assert.deepEqual(ev.input.edits, [{ oldText: "original content", newText: "hand-edited whole" }]);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("reject blocks with exact reason", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "x");
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") reply(sock, m.id, ["DIFF_REJECTED"]); });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const res = await pi.fire("tool_call", writeEvent(path, "y"), { signal: undefined });
    const block = res.find((r) => r?.block);
    assert.ok(block);
    assert.equal(block.reason, "User rejected this change in the IDE diff viewer");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("outside-workspace path sends no openDiff", async () => {
  const ws = tempWorkspace();
  const outside = join(tmpdir(), "pi-ide-outside.kt");
  const srv = await makeServer(() => {});
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const res = await pi.fire("tool_call", writeEvent(outside, "y"), { signal: undefined });
    await new Promise((r) => setTimeout(r, 50));
    assert.equal(srv.received.some((m) => m.method === "openDiff"), false);
    assert.equal(res.find((r) => r?.block), undefined);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("stale oldText sends no openDiff (pass through)", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "actual content");
  const srv = await makeServer(() => {});
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const res = await pi.fire("tool_call", editEvent(path, [{ oldText: "not present", newText: "x" }]), { signal: undefined });
    await new Promise((r) => setTimeout(r, 50));
    assert.equal(srv.received.some((m) => m.method === "openDiff"), false);
    assert.equal(res.find((r) => r?.block), undefined);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("server dies mid-request does not block", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "x");
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") sock.close(); });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const res = await pi.fire("tool_call", writeEvent(path, "y"), { signal: undefined });
    assert.equal(res.find((r) => r?.block), undefined, "bridge failure must pass through");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("abort via ctx.signal sends diff_cancel and passes through", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "x");
  const srv = await makeServer(() => { /* never answer openDiff */ });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ac = new AbortController();
    const pending = pi.fire("tool_call", writeEvent(path, "y"), { signal: ac.signal });
    await new Promise((r) => setTimeout(r, 60));
    ac.abort();
    const res = await pending;
    await new Promise((r) => setTimeout(r, 50));
    assert.ok(srv.received.some((m) => m.method === "diff_cancel"), "diff_cancel sent");
    assert.equal(res.find((r) => r?.block), undefined, "abort passes through");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("CRLF file: multi-line LF oldText still engages review", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "crlf.kt");
  writeFileSync(path, "foo\r\nbar\r\n");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = editEvent(path, [{ oldText: "foo\nbar", newText: "baz\nqux" }]);
    await pi.fire("tool_call", ev, { signal: undefined });
    assert.ok(captured, "review must engage on a CRLF file");
    assert.equal(captured.new_file_contents, "baz\nqux\n");
    assert.equal(captured.writeOnApply, false);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("BOM file: edit engages and hand-edit whole-file replace strips BOM", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "bom.kt");
  writeFileSync(path, "\uFEFForiginal");
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") reply(sock, m.id, ["FILE_SAVED", "hand-edited"]); });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = editEvent(path, [{ oldText: "original", newText: "changed" }]);
    await pi.fire("tool_call", ev, { signal: undefined });
    assert.deepEqual(ev.input.edits, [{ oldText: "original", newText: "hand-edited" }]);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("mode tool-only sends no openDiff", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "x");
  const srv = await makeServer(() => {});
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  const settings = new SettingsCache();
  settings.current.diffReviewMode = "tool-only";
  try {
    setupInterception(pi as any, client, settings, ws.folders);
    await pi.fire("tool_call", writeEvent(path, "y"), { signal: undefined });
    await new Promise((r) => setTimeout(r, 50));
    assert.equal(srv.received.some((m) => m.method === "openDiff"), false);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

// ---- skipDiffForAutoApprove toggle + installed auto-approve build ----

function tempAgentDirWithPermissionSystem(version: string | null, scoped = true): { dir: string; cleanup: () => void } {
  const dir = mkdtempSync(join(tmpdir(), "pi-ide-agent-"));
  if (version !== null) {
    const pkgDir = join(dir, "npm", "node_modules", scoped ? "@gotgenes/pi-permission-system" : "pi-permission-system");
    mkdirSync(pkgDir, { recursive: true });
    writeFileSync(join(pkgDir, "package.json"), JSON.stringify({ name: "pi-permission-system", version }));
  }
  return { dir, cleanup: () => rmSync(dir, { recursive: true, force: true }) };
}

test("detectAutoApproveBuild: marker version true, plain version false, missing false", () => {
  const marker = tempAgentDirWithPermissionSystem("46.2.0-auto-approve.1");
  const plain = tempAgentDirWithPermissionSystem("46.1.0");
  const missing = tempAgentDirWithPermissionSystem(null);
  const unscoped = tempAgentDirWithPermissionSystem("47.0.0-auto-approve", false);
  try {
    assert.equal(detectAutoApproveBuild(marker.dir), true);
    assert.equal(detectAutoApproveBuild(plain.dir), false);
    assert.equal(detectAutoApproveBuild(missing.dir), false);
    assert.equal(detectAutoApproveBuild(unscoped.dir), true);
  } finally {
    marker.cleanup(); plain.cleanup(); missing.cleanup(); unscoped.cleanup();
  }
});

test("toggle off: auto-approve decision no longer skips the diff", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  const settings = new SettingsCache();
  settings.apply({ skipDiffForAutoApprove: false });
  try {
    setupInterception(pi as any, client, settings, ws.folders);
    pi.fireEvent("permissions:ready", { sessionId: "s1" });
    pi.fireEvent("permissions:decision", { resolution: "auto_approved", forwarding: null });
    await pi.fire("tool_call", writeEvent(path, "hello"), { signal: undefined });
    assert.ok(captured, "diff opens when the toggle is off");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("installed auto-approve build without runtime signals keeps the diff (ask mode)", async () => {
  const ws = tempWorkspace();
  const agent = tempAgentDirWithPermissionSystem("46.2.0-auto-approve.1");
  const prevAgentDir = process.env.PI_CODING_AGENT_DIR;
  process.env.PI_CODING_AGENT_DIR = agent.dir;
  const path = join(ws.dir, "a.kt");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = writeEvent(path, "hello");
    const res = await pi.fire("tool_call", ev, { signal: undefined });
    assert.ok(captured, "build capability alone must not disable review (tofix #4)");
    assert.equal(res.find((r) => r?.block), undefined);
    assert.equal(ev.input.content, "hello");
  } finally {
    if (prevAgentDir === undefined) delete process.env.PI_CODING_AGENT_DIR;
    else process.env.PI_CODING_AGENT_DIR = prevAgentDir;
    client.close(); await srv.close(); ws.cleanup(); agent.cleanup();
  }
});
// ---- Task 1: relative paths and dot segments (tofix #1) ----

test("relative-path edit resolves against ctx.cwd and opens the diff", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "foo bar");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    await pi.fire("tool_call", editEvent("a.kt", [{ oldText: "foo", newText: "baz" }]), { cwd: ws.dir, signal: undefined });
    assert.ok(captured, "relative edit must engage review");
    assert.equal(captured.old_file_path, normalizePath(path));
    assert.equal(captured.new_file_contents, "baz bar");
    assert.equal(captured.tab_name, "edit: a.kt");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("relative-path write resolves against ctx.cwd and opens the diff", async () => {
  const ws = tempWorkspace();
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    await pi.fire("tool_call", writeEvent("new.kt", "hello"), { cwd: ws.dir, signal: undefined });
    assert.ok(captured, "relative write must engage review");
    assert.equal(captured.old_file_path, normalizePath(join(ws.dir, "new.kt")));
    assert.equal(captured.tab_name, "write: new.kt");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("absolute path with .. escaping the workspace passes through", async () => {
  const ws = tempWorkspace();
  let diffSent = false;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { diffSent = true; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev = writeEvent(ws.dir + "/../outside.kt", "hello");
    const res = await pi.fire("tool_call", ev, { cwd: ws.dir, signal: undefined });
    assert.equal(diffSent, false, "outside-workspace target must not open a diff");
    assert.equal(res.find((r) => r?.block), undefined);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("absolute path with .. resolving inside the workspace opens the diff", async () => {
  const ws = tempWorkspace();
  mkdirSync(join(ws.dir, "sub"));
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "foo");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    await pi.fire("tool_call", editEvent(ws.dir + "/sub/../a.kt", [{ oldText: "foo", newText: "baz" }]), { cwd: ws.dir, signal: undefined });
    assert.ok(captured, "canonicalized inside path must engage review");
    assert.equal(captured.old_file_path, normalizePath(path));
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

// ---- Task 2: fuzzy edits must engage review (tofix #3) ----

test("fuzzy-matchable edit (trailing whitespace) opens the diff with pi's result", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "foo   \nbar");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    await pi.fire("tool_call", editEvent(path, [{ oldText: "foo\nbar", newText: "baz\nqux" }]), { signal: undefined });
    assert.ok(captured, "natively-successful fuzzy edit must engage review");
    assert.equal(captured.new_file_contents, "baz\nqux");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("chained multi-edit (pi would reject) passes through without a diff", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "a");
  let diffSent = false;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { diffSent = true; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const res = await pi.fire("tool_call", editEvent(path, [{ oldText: "a", newText: "b" }, { oldText: "b", newText: "c" }]), { signal: undefined });
    assert.equal(diffSent, false, "pi rejects chained edits natively; no false preview");
    assert.equal(res.find((r) => r?.block), undefined);
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

// ---- Task 4: same-file batch projection (tofix #7) ----
// pi's parallel pipeline preflights ALL sibling tool_call hooks before executing
// any native write, so the second preview must use the first approved content.

test("second same-file preview includes the first approved edit", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "one\ntwo");
  const captured: any[] = [];
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured.push(m.params); reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev1 = editEvent(path, [{ oldText: "one", newText: "ONE" }]);
    const ev2 = editEvent(path, [{ oldText: "two", newText: "TWO" }]);
    // Real pi ordering: both preflights complete before either native write.
    await pi.fire("tool_call", ev1, { signal: undefined });
    await pi.fire("tool_call", ev2, { signal: undefined });
    assert.equal(captured.length, 2);
    assert.equal(captured[0].new_file_contents, "ONE\ntwo");
    assert.equal(captured[1].new_file_contents, "ONE\nTWO", "second diff must contain the first change");
    // Native writes now happen; tool_result clears the projection.
    writeFileSync(path, "ONE\nTWO");
    await pi.fire("tool_result", { toolName: "edit", input: ev1.input }, { signal: undefined });
    await pi.fire("tool_result", { toolName: "edit", input: ev2.input }, { signal: undefined });
    const ev3 = editEvent(path, [{ oldText: "ONE", newText: "1" }]);
    await pi.fire("tool_call", ev3, { signal: undefined });
    assert.equal(captured[2].new_file_contents, "1\nTWO", "after tool_result, disk is authoritative again");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("hand-edited second same-file diff replaces against the projected base", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "one\ntwo");
  let n = 0;
  const srv = await makeServer((m, sock) => {
    if (m.method === "openDiff") {
      n++;
      reply(sock, m.id, ["FILE_SAVED", n === 1 ? m.params.new_file_contents : "ONE\nTWO-HAND"]);
    }
  });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const ev1 = editEvent(path, [{ oldText: "one", newText: "ONE" }]);
    const ev2 = editEvent(path, [{ oldText: "two", newText: "TWO" }]);
    await pi.fire("tool_call", ev1, { signal: undefined });
    await pi.fire("tool_call", ev2, { signal: undefined });
    assert.deepEqual(ev2.input.edits, [{ oldText: "ONE\ntwo", newText: "ONE\nTWO-HAND" }],
      "whole-file oldText must match disk AFTER the first native write");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("rejected first edit leaves no projection for the second", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "one\ntwo");
  const captured: any[] = [];
  let n = 0;
  const srv = await makeServer((m, sock) => {
    if (m.method === "openDiff") {
      n++; captured.push(m.params);
      reply(sock, m.id, n === 1 ? ["DIFF_REJECTED"] : ["FILE_SAVED", m.params.new_file_contents]);
    }
  });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    const res1 = await pi.fire("tool_call", editEvent(path, [{ oldText: "one", newText: "ONE" }]), { signal: undefined });
    assert.ok(res1.find((r) => r?.block), "rejection blocks");
    await pi.fire("tool_call", editEvent(path, [{ oldText: "two", newText: "TWO" }]), { signal: undefined });
    assert.equal(captured[1].new_file_contents, "one\nTWO", "no projection from a rejected diff");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

// ---- Review C1: @-prefixed paths must engage review (pi strips @ natively) ----

test("@-prefixed relative edit engages review against the real target", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "foo bar");
  let captured: any = null;
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured = m.params; reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    await pi.fire("tool_call", editEvent("@a.kt", [{ oldText: "foo", newText: "baz" }]), { cwd: ws.dir, signal: undefined });
    assert.ok(captured, "@a.kt resolves to a.kt natively — review must engage");
    assert.equal(captured.old_file_path, normalizePath(path));
    assert.equal(captured.new_file_contents, "baz bar");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

// ---- Review I1: projection must not leak past an aborted batch or session ----

test("agent_end clears projections for approved-but-never-executed calls", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "one\ntwo");
  const captured: any[] = [];
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured.push(m.params); reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    // Approve an edit, but the batch aborts before pi executes it: no tool_result ever fires.
    await pi.fire("tool_call", editEvent(path, [{ oldText: "one", newText: "ONE" }]), { signal: undefined });
    await pi.fire("agent_end", { messages: [] }, {});
    // Next turn: disk is authoritative again — preview must NOT contain the phantom ONE.
    await pi.fire("tool_call", editEvent(path, [{ oldText: "two", newText: "TWO" }]), { signal: undefined });
    assert.equal(captured[1].new_file_contents, "one\nTWO", "projection must not survive agent_end");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});

test("session_start clears stale projections", async () => {
  const ws = tempWorkspace();
  const path = join(ws.dir, "a.kt");
  writeFileSync(path, "one\ntwo");
  const captured: any[] = [];
  const srv = await makeServer((m, sock) => { if (m.method === "openDiff") { captured.push(m.params); reply(sock, m.id, ["FILE_SAVED", m.params.new_file_contents]); } });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    setupInterception(pi as any, client, new SettingsCache(), ws.folders);
    await pi.fire("tool_call", editEvent(path, [{ oldText: "one", newText: "ONE" }]), { signal: undefined });
    await pi.fire("session_start", {}, { ui: {} });
    await pi.fire("tool_call", editEvent(path, [{ oldText: "two", newText: "TWO" }]), { signal: undefined });
    assert.equal(captured[1].new_file_contents, "one\nTWO");
  } finally {
    client.close(); await srv.close(); ws.cleanup();
  }
});
