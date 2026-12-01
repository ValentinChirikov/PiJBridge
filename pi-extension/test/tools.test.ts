import { test } from "node:test";
import assert from "node:assert/strict";
import { WebSocketServer, type WebSocket } from "ws";
import type { AddressInfo } from "node:net";
import { BridgeClient } from "../src/client.ts";
import type { IdeInfo } from "../src/discovery.ts";
import { SettingsCache } from "../src/settings.ts";
import { registerBridgeTools, TOOL_NAMES } from "../src/tools.ts";

const info = (port: number): IdeInfo => ({ port, authToken: "tok", workspaceFolders: [], ideName: "test" });

function fakePi() {
  const tools = new Map<string, any>();
  return {
    tools,
    registerTool(def: any) { tools.set(def.name, def); },
    on(_event: string, _handler: any) {},
    registerCommand(_name: string, _def: any) {},
  };
}

async function makeServer(onConn: (ws: WebSocket) => void) {
  const wss = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  await new Promise<void>((r) => wss.once("listening", () => r()));
  const port = (wss.address() as AddressInfo).port;
  wss.on("connection", (ws) => onConn(ws));
  return { port, close: () => new Promise<void>((r) => wss.close(() => r())) };
}

async function connectedClient(port: number): Promise<BridgeClient> {
  const client = new BridgeClient(info(port), { backoffMs: 20 });
  client.connect();
  await new Promise<void>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error("connect timeout")), 3000);
    client.onStateChange((s) => { if (s === "connected") { clearTimeout(t); resolve(); } });
  });
  return client;
}

const exec = (pi: any, name: string, params: any) =>
  pi.tools.get(name).execute("tc1", params, undefined, undefined, {});

test("registers exactly the 8 bridge tools", async () => {
  const srv = await makeServer(() => {});
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    registerBridgeTools(pi as any, client, new SettingsCache());
    assert.equal(pi.tools.size, 8);
    for (const name of TOOL_NAMES) assert.ok(pi.tools.has(name), `missing ${name}`);
  } finally {
    client.close(); await srv.close();
  }
});

test("execute proxies params verbatim and returns server content", async () => {
  let received: any = null;
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id !== undefined) {
        received = m;
        ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, result: { content: [{ type: "text", text: "OK" }], isError: false } }));
      }
    });
  });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    registerBridgeTools(pi as any, client, new SettingsCache());
    const res = await exec(pi, "openFile", { filePath: "a.kt", makeFrontmost: true });
    assert.deepEqual(received.params, { filePath: "a.kt", makeFrontmost: true });
    assert.equal(received.method, "openFile");
    assert.deepEqual(res.content, [{ type: "text", text: "OK" }]);
    assert.equal(res.isError, false);
  } finally {
    client.close(); await srv.close();
  }
});

test("propagates top-level isError from server", async () => {
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id !== undefined) ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, result: { content: [{ type: "text", text: "boom" }], isError: true } }));
    });
  });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  try {
    registerBridgeTools(pi as any, client, new SettingsCache());
    const res = await exec(pi, "reformat_file", { filePath: "a.kt" });
    assert.equal(res.isError, true);
    assert.deepEqual(res.content, [{ type: "text", text: "boom" }]);
  } finally {
    client.close(); await srv.close();
  }
});

test("disconnected returns error content without throwing", async () => {
  const client = new BridgeClient(info(1), { backoffMs: 20 }); // never connected
  const pi = fakePi();
  registerBridgeTools(pi as any, client, new SettingsCache());
  const res = await exec(pi, "openFile", { filePath: "a.kt" });
  assert.equal(res.isError, true);
  assert.match(res.content[0].text, /IDE bridge/);
  client.close();
});

test("openDiff guarded when mode is off (no request sent)", async () => {
  let requestSeen = false;
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.method === "openDiff") requestSeen = true;
    });
  });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  const settings = new SettingsCache();
  settings.current.diffReviewMode = "off";
  try {
    registerBridgeTools(pi as any, client, settings);
    const res = await exec(pi, "openDiff", { old_file_path: "a", new_file_path: "a", new_file_contents: "x", tab_name: "t" });
    assert.equal(res.isError, true);
    assert.match(res.content[0].text, /disabled in IDE settings/);
    await new Promise((r) => setTimeout(r, 50));
    assert.equal(requestSeen, false);
  } finally {
    client.close(); await srv.close();
  }
});

test("settings_changed notification updates SettingsCache", async () => {
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.method === "ide_connected") {
        ws.send(JSON.stringify({ jsonrpc: "2.0", method: "settings_changed", params: { diffReviewMode: "tool-only", shareSelection: false, shareDiagnostics: true } }));
      }
    });
  });
  const client = await connectedClient(srv.port);
  const pi = fakePi();
  const settings = new SettingsCache();
  try {
    registerBridgeTools(pi as any, client, settings);
    await new Promise((r) => setTimeout(r, 80));
    assert.equal(settings.current.diffReviewMode, "tool-only");
    assert.equal(settings.current.shareSelection, false);
    assert.equal(settings.current.shareDiagnostics, true);
  } finally {
    client.close(); await srv.close();
  }
});