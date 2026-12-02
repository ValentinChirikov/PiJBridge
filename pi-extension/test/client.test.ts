import { test } from "node:test";
import assert from "node:assert/strict";
import { WebSocketServer, type WebSocket } from "ws";
import type { AddressInfo } from "node:net";
import { BridgeClient, type BridgeState } from "../src/client.ts";
import type { IdeInfo } from "../src/discovery.ts";

const info = (port: number): IdeInfo => ({ port, authToken: "tok", workspaceFolders: [], ideName: "test" });

async function makeServer(onConn: (ws: WebSocket, url: string) => void) {
  const wss = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  await new Promise<void>((r) => wss.once("listening", () => r()));
  const port = (wss.address() as AddressInfo).port;
  wss.on("connection", (ws, req) => onConn(ws, req.url ?? ""));
  return { port, close: () => new Promise<void>((r) => wss.close(() => r())) };
}

function waitForState(client: BridgeClient, target: BridgeState, timeout = 4000): Promise<void> {
  return new Promise((resolve, reject) => {
    if (client.state === target) return resolve();
    const t = setTimeout(() => reject(new Error(`timeout waiting for ${target} (state=${client.state})`)), timeout);
    client.onStateChange((s) => {
      if (s === target) { clearTimeout(t); resolve(); }
    });
  });
}

const send = (ws: WebSocket, obj: unknown) => ws.send(JSON.stringify(obj));

test("round-trip request resolves with result", async () => {
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id !== undefined) send(ws, { jsonrpc: "2.0", id: m.id, result: { ok: true, echo: m.params } });
    });
  });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const res = await client.request("openFile", { filePath: "a" });
    assert.deepEqual(res, { ok: true, echo: { filePath: "a" } });
  } finally {
    client.close(); await srv.close();
  }
});

test("RPC error rejects with message", async () => {
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id !== undefined) send(ws, { jsonrpc: "2.0", id: m.id, error: { code: -32601, message: "no such method" } });
    });
  });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    await assert.rejects(client.request("bogus"), /no such method/);
  } finally {
    client.close(); await srv.close();
  }
});

test("notification callback fires", async () => {
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.method === "ide_connected") send(ws, { jsonrpc: "2.0", method: "selection_changed", params: { text: "hi" } });
    });
  });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    const got = new Promise<any>((resolve) => client.onNotification((method, params) => resolve({ method, params })));
    client.connect();
    const n = await got;
    assert.equal(n.method, "selection_changed");
    assert.deepEqual(n.params, { text: "hi" });
  } finally {
    client.close(); await srv.close();
  }
});

test("socket close rejects pending request and reconnects", async () => {
  let serverWs: WebSocket | null = null;
  const srv = await makeServer((ws) => { serverWs = ws; /* do not answer requests */ });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const pending = client.request("openDiff", {});
    const rejected = assert.rejects(pending, /disconnected/);
    // Give the request a moment to be sent, then drop the socket.
    await new Promise((r) => setTimeout(r, 50));
    serverWs!.close();
    await rejected;
    await waitForState(client, "disconnected");
    await waitForState(client, "connected"); // server still listening -> reconnect succeeds
  } finally {
    client.close(); await srv.close();
  }
});

test("abort sends diff_cancel with matching id and rejects AbortError", async () => {
  const received: any[] = [];
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => received.push(JSON.parse(String(d)))); // never answer
  });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const ac = new AbortController();
    const pending = client.request("openDiff", { tab_name: "x" }, ac.signal);
    const rejected = assert.rejects(pending, (e: Error) => e.name === "AbortError");
    await new Promise((r) => setTimeout(r, 50));
    ac.abort();
    await rejected;
    await new Promise((r) => setTimeout(r, 50));
    const req = received.find((m) => m.method === "openDiff");
    const cancel = received.find((m) => m.method === "diff_cancel");
    assert.ok(req, "openDiff request sent");
    assert.ok(cancel, "diff_cancel sent");
    assert.equal(cancel.params.id, req.id);
  } finally {
    client.close(); await srv.close();
  }
});

test("reconnect re-establishes the connection", async () => {
  let connections = 0;
  const srv = await makeServer(() => { connections++; });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    client.reconnect();
    await waitForState(client, "connected");
    assert.ok(connections >= 2, "server saw a second connection");
  } finally {
    client.close(); await srv.close();
  }
});

test("wrong-token close 1008 leaves state disconnected without throwing", async () => {
  const srv = await makeServer((ws, url) => {
    if (!url.includes("token=tok")) ws.close(1008, "invalid token");
  });
  const client = new BridgeClient({ ...info(srv.port), authToken: "WRONG" }, { backoffMs: 50 });
  try {
    client.connect(); // must not throw
    await waitForState(client, "disconnected");
    assert.equal(client.state, "disconnected");
  } finally {
    client.close(); await srv.close();
  }
});
// ---- Task 5: deadlines + abort policy (tofix #11, #20) ----

test("silent server: request times out, pending cleaned, next request works", async () => {
  let n = 0;
  const srv = await makeServer((ws, _url) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id === undefined) return;
      n++;
      if (n > 1) send(ws, { jsonrpc: "2.0", id: m.id, result: { ok: true } });
    });
  });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20, requestTimeoutMs: 60 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const guard = new Promise((_r, rej) => setTimeout(() => rej(new Error("guard: request never settled")), 500));
    await assert.rejects(Promise.race([client.request("openFile", { filePath: "a" }), guard]), /timed out/);
    const res = await client.request("openFile", { filePath: "b" });
    assert.deepEqual(res, { ok: true });
  } finally {
    client.close(); await srv.close();
  }
});

test("openDiff is interactive: no deadline applied", async () => {
  const srv = await makeServer((ws) => {
    ws.on("message", (d) => {
      const m = JSON.parse(String(d));
      if (m.id !== undefined) setTimeout(() => send(ws, { jsonrpc: "2.0", id: m.id, result: { content: [] } }), 120);
    });
  });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20, requestTimeoutMs: 40 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const res = await client.request("openDiff", {});
    assert.deepEqual(res, { content: [] });
  } finally {
    client.close(); await srv.close();
  }
});

test("aborting a non-diff request sends NO diff_cancel", async () => {
  const frames: any[] = [];
  const srv = await makeServer((ws) => { ws.on("message", (d) => frames.push(JSON.parse(String(d)))); });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const ac = new AbortController();
    const p = client.request("openFile", { filePath: "a" }, ac.signal);
    await new Promise((r) => setTimeout(r, 30)); // let the request frame arrive
    ac.abort();
    await assert.rejects(p, (e: any) => e.name === "AbortError");
    await new Promise((r) => setTimeout(r, 30));
    assert.equal(frames.filter((f) => f.method === "diff_cancel").length, 0);
  } finally {
    client.close(); await srv.close();
  }
});

test("aborting a transmitted openDiff DOES send diff_cancel with its id", async () => {
  const frames: any[] = [];
  const srv = await makeServer((ws) => { ws.on("message", (d) => frames.push(JSON.parse(String(d)))); });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const ac = new AbortController();
    const p = client.request("openDiff", {}, ac.signal);
    await new Promise((r) => setTimeout(r, 30));
    ac.abort();
    await assert.rejects(p, (e: any) => e.name === "AbortError");
    await new Promise((r) => setTimeout(r, 30));
    const cancels = frames.filter((f) => f.method === "diff_cancel");
    assert.equal(cancels.length, 1);
    const req = frames.find((f) => f.method === "openDiff");
    assert.equal(cancels[0].params.id, req.id);
  } finally {
    client.close(); await srv.close();
  }
});

test("pre-aborted signal rejects without allocating or sending anything", async () => {
  const frames: any[] = [];
  const srv = await makeServer((ws) => { ws.on("message", (d) => frames.push(JSON.parse(String(d)))); });
  const client = new BridgeClient(info(srv.port), { backoffMs: 20 });
  try {
    client.connect();
    await waitForState(client, "connected");
    const ac = new AbortController();
    ac.abort();
    await assert.rejects(client.request("openDiff", {}, ac.signal), (e: any) => e.name === "AbortError");
    await new Promise((r) => setTimeout(r, 30));
    assert.equal(frames.filter((f) => f.method === "openDiff" || f.method === "diff_cancel").length, 0);
  } finally {
    client.close(); await srv.close();
  }
});
