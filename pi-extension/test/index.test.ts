import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, writeFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import extension, { ideStatusText } from "../src/index.ts";
import { discover } from "../src/discovery.ts";

test("status shows the IDE product name without prefix; disconnected keeps one", () => {
  assert.equal(ideStatusText("connected", "IntelliJ IDEA"), "IntelliJ IDEA");
  assert.equal(ideStatusText("connected", "DataGrip"), "DataGrip");
  assert.equal(ideStatusText("connected", "WebStorm"), "WebStorm");
  assert.equal(ideStatusText("disconnected", "DataGrip"), "IDE: disconnected");
});

test("status uses the theme accent token when a fg is supplied", () => {
  const fg = (token: string, text: string) => `<${token}>${text}</>`;
  assert.equal(ideStatusText("connected", "DataGrip", fg), "<accent>DataGrip</>");
  assert.equal(ideStatusText("disconnected", "DataGrip", fg), "IDE: disconnected");
});

test("ideName comes from the lockfile, not a static string", () => {
  const home = mkdtempSync(join(tmpdir(), "pi-ide-home-"));
  try {
    mkdirSync(join(home, ".pi", "ide"), { recursive: true });
    writeFileSync(
      join(home, ".pi", "ide", "4321.lock"),
      JSON.stringify({ authToken: "t", workspaceFolders: [], ideName: "WebStorm" }),
    );
    const info = discover({ PI_IDE_PORT: "4321" } as any, home);
    assert.equal(info?.ideName, "WebStorm");
    assert.equal(ideStatusText("connected", info!.ideName), "WebStorm");
  } finally {
    rmSync(home, { recursive: true, force: true });
  }
});

test("inert without PI_IDE_PORT: registers nothing", () => {
  const saved = process.env.PI_IDE_PORT;
  delete process.env.PI_IDE_PORT;
  try {
    const counts = { tools: 0, commands: 0, events: 0 };
    const fakePi = {
      registerTool() { counts.tools++; },
      registerCommand() { counts.commands++; },
      on() { counts.events++; },
    };
    extension(fakePi as any);
    assert.deepEqual(counts, { tools: 0, commands: 0, events: 0 });
  } finally {
    if (saved !== undefined) process.env.PI_IDE_PORT = saved;
  }
});
// ---- Task 6: setup-mcp preserves invalid config (tofix #13) ----

import { readFileSync } from "node:fs";
import { CONFIG_DIR_NAME } from "@earendil-works/pi-coding-agent";

function activePi() {
  const commands = new Map<string, any>();
  const handlers = new Map<string, Function[]>();
  return {
    commands,
    registerTool() {},
    registerCommand(name: string, def: any) { commands.set(name, def); },
    on(event: string, h: Function) { if (!handlers.has(event)) handlers.set(event, []); handlers.get(event)!.push(h); },
    async fire(event: string, obj: any = {}, ctx: any = {}): Promise<any[]> {
      return Promise.all((handlers.get(event) ?? []).map((h) => h(obj, ctx)));
    },
    events: { on() {} },
  };
}

function withIdeEnv<T>(fn: (home: string) => T): T {
  const home = mkdtempSync(join(tmpdir(), "pi-ide-home-"));
  mkdirSync(join(home, ".pi", "ide"), { recursive: true });
  writeFileSync(join(home, ".pi", "ide", "4321.lock"), JSON.stringify({ authToken: "t", workspaceFolders: [], ideName: "TestIDE" }));
  const saved = { port: process.env.PI_IDE_PORT, home: process.env.HOME, profile: process.env.USERPROFILE };
  process.env.PI_IDE_PORT = "4321";
  process.env.HOME = home;
  process.env.USERPROFILE = home;
  try {
    return fn(home);
  } finally {
    if (saved.port === undefined) delete process.env.PI_IDE_PORT; else process.env.PI_IDE_PORT = saved.port;
    if (saved.home === undefined) delete process.env.HOME; else process.env.HOME = saved.home;
    if (saved.profile === undefined) delete process.env.USERPROFILE; else process.env.USERPROFILE = saved.profile;
    rmSync(home, { recursive: true, force: true });
  }
}

async function runSetupMcp(existing: string | null): Promise<{ fileContent: string | null; notifications: { msg: string; level: string }[] }> {
  return withIdeEnv(async (_home) => {
    const project = mkdtempSync(join(tmpdir(), "pi-ide-proj-"));
    const notifications: { msg: string; level: string }[] = [];
    try {
      const pi = activePi();
      extension(pi as any);
      const ide = pi.commands.get("ide");
      assert.ok(ide, "ide command registered");
      const file = join(project, CONFIG_DIR_NAME, "mcp.json");
      if (existing !== null) {
        mkdirSync(join(project, CONFIG_DIR_NAME), { recursive: true });
        writeFileSync(file, existing);
      }
      const ctx = { cwd: project, ui: { confirm: async () => true, notify: (msg: string, level: string) => notifications.push({ msg, level }) } };
      await ide.handler("setup-mcp", ctx);
      let fileContent: string | null = null;
      try { fileContent = readFileSync(file, "utf8"); } catch { /* absent */ }
      return { fileContent, notifications };
    } finally {
      rmSync(project, { recursive: true, force: true });
    }
  }) as any;
}

test("setup-mcp: unparseable mcp.json is preserved, error reported", async () => {
  const broken = "{ this is not json";
  const { fileContent, notifications } = await runSetupMcp(broken);
  assert.equal(fileContent, broken, "file must be left untouched");
  assert.ok(notifications.some((n) => n.level === "error"), "error notification expected");
});

test("setup-mcp: JSON null root is preserved, error reported", async () => {
  const { fileContent, notifications } = await runSetupMcp("null");
  assert.equal(fileContent, "null");
  assert.ok(notifications.some((n) => n.level === "error"));
});

test("setup-mcp: valid config gains intellij-index and keeps other servers", async () => {
  const existing = JSON.stringify({ mcpServers: { other: { url: "http://x" } } });
  const { fileContent, notifications } = await runSetupMcp(existing);
  assert.ok(fileContent);
  const parsed = JSON.parse(fileContent!);
  assert.deepEqual(parsed.mcpServers.other, { url: "http://x" });
  assert.ok(parsed.mcpServers["intellij-index"].url);
  assert.equal(notifications.filter((n) => n.level === "error").length, 0);
});

// ---- Test gaps: active extension-factory lifecycle ----

import { WebSocketServer } from "ws";
import type { AddressInfo } from "node:net";

test("active factory registers without a socket; one connection on session_start; idempotent shutdown", async () => {
  let connections = 0;
  const wss = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  await new Promise<void>((r) => wss.once("listening", () => r()));
  const port = (wss.address() as AddressInfo).port;
  wss.on("connection", (ws) => {
    connections++;
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id !== undefined) ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, result: {} }));
    });
  });
  const home = mkdtempSync(join(tmpdir(), "pi-ide-home-"));
  mkdirSync(join(home, ".pi", "ide"), { recursive: true });
  writeFileSync(join(home, ".pi", "ide", `${port}.lock`), JSON.stringify({ authToken: "t", workspaceFolders: [], ideName: "TestIDE" }));
  const saved = { port: process.env.PI_IDE_PORT, home: process.env.HOME, profile: process.env.USERPROFILE };
  process.env.PI_IDE_PORT = String(port);
  process.env.HOME = home;
  process.env.USERPROFILE = home;
  try {
    const pi = activePi();
    extension(pi as any);
    assert.ok(pi.commands.size > 0, "active factory registers commands");
    assert.equal(connections, 0, "factory itself must open no socket");

    await pi.fire("session_start", {}, { ui: { setStatus() {}, notify() {} } });
    await new Promise((r) => setTimeout(r, 300));
    assert.equal(connections, 1, "exactly one connection after session_start");

    await pi.fire("session_shutdown");
    await pi.fire("session_shutdown"); // idempotent
    await new Promise((r) => setTimeout(r, 100));
    assert.equal(connections, 1, "shutdown must not reconnect");
  } finally {
    if (saved.port === undefined) delete process.env.PI_IDE_PORT; else process.env.PI_IDE_PORT = saved.port;
    if (saved.home === undefined) delete process.env.HOME; else process.env.HOME = saved.home;
    if (saved.profile === undefined) delete process.env.USERPROFILE; else process.env.USERPROFILE = saved.profile;
    rmSync(home, { recursive: true, force: true });
    await new Promise<void>((r) => wss.close(() => r()));
  }
});
