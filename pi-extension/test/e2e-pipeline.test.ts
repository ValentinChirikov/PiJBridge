/**
 * End-to-end through pi's REAL prepare/execute tool loop (pi-agent-core Agent +
 * the real native edit tool from pi-coding-agent): two same-file edits in one
 * assistant turn must review against projected content, and a hand-edited second
 * diff must apply natively afterwards (tofix #7, Test Gaps).
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { WebSocketServer, type WebSocket } from "ws";
import type { AddressInfo } from "node:net";
import { mkdtempSync, writeFileSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { Agent } from "@earendil-works/pi-agent-core";
import { createAssistantMessageEventStream } from "@earendil-works/pi-ai";
import { createEditToolDefinition } from "@earendil-works/pi-coding-agent";
import { BridgeClient } from "../src/client.ts";
import { SettingsCache } from "../src/settings.ts";
import { setupInterception } from "../src/intercept.ts";
import { normalizePath } from "../src/paths.ts";
import type { IdeInfo } from "../src/discovery.ts";

function fakePi() {
  const handlers = new Map<string, Function[]>();
  return {
    on(event: string, h: Function) { if (!handlers.has(event)) handlers.set(event, []); handlers.get(event)!.push(h); },
    async fire(event: string, obj: any, ctx: any): Promise<any[]> {
      return Promise.all((handlers.get(event) ?? []).map((h) => h(obj, ctx)));
    },
    events: { on() {} },
  };
}

const info = (port: number): IdeInfo => ({ port, authToken: "tok", workspaceFolders: [], ideName: "test" });

async function makeIde(onDiff: (params: any, ws: WebSocket, id: number) => void) {
  const wss = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  await new Promise<void>((r) => wss.once("listening", () => r()));
  const port = (wss.address() as AddressInfo).port;
  const diffs: any[] = [];
  wss.on("connection", (ws) => ws.on("message", (d) => {
    const m = JSON.parse(String(d));
    if (m.method === "openDiff") { diffs.push(m.params); onDiff(m.params, ws, m.id); }
    else if (m.id !== undefined) ws.send(JSON.stringify({ jsonrpc: "2.0", id: m.id, result: {} }));
  }));
  return { port, diffs, close: () => new Promise<void>((r) => wss.close(() => r())) };
}

const reply = (ws: WebSocket, id: number, texts: string[]) =>
  ws.send(JSON.stringify({ jsonrpc: "2.0", id, result: { content: texts.map((t) => ({ type: "text", text: t })), isError: false } }));

const fakeModel = {
  id: "fake", name: "fake", api: "openai-completions", provider: "openai", baseUrl: "",
  reasoning: false, input: ["text"], cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 },
  contextWindow: 100000, maxTokens: 4096,
} as any;

function assistant(content: any[], stopReason: string) {
  return {
    role: "assistant", content, api: "openai-completions", provider: "openai", model: "fake",
    usage: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, totalTokens: 0, cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0, total: 0 } },
    stopReason, timestamp: Date.now(),
  } as any;
}

/** streamFn: first turn issues two same-file edit tool calls; second turn stops. */
function twoEditStream(path: string) {
  let turn = 0;
  return () => {
    const stream = createAssistantMessageEventStream();
    turn++;
    const msg = turn === 1
      ? assistant([
          { type: "toolCall", id: "c1", name: "edit", arguments: { path, edits: [{ oldText: "one", newText: "ONE" }] } },
          { type: "toolCall", id: "c2", name: "edit", arguments: { path, edits: [{ oldText: "two", newText: "TWO" }] } },
        ], "toolUse")
      : assistant([{ type: "text", text: "done" }], "stop");
    stream.push({ type: "done", reason: turn === 1 ? "toolUse" : "stop", message: msg } as any);
    stream.end(msg);
    return stream;
  };
}

async function runPipeline(handEditSecond: boolean): Promise<{ diffs: any[]; disk: string; errors: string[] }> {
  const dir = mkdtempSync(join(tmpdir(), "pi-ide-e2e-"));
  const path = join(dir, "a.kt");
  writeFileSync(path, "one\ntwo");
  const ide = await makeIde((params, ws, id) => {
    const second = ide.diffs.length === 2;
    reply(ws, id, ["FILE_SAVED", handEditSecond && second ? "ONE\nTWO-HAND" : params.new_file_contents]);
  });
  const client = new BridgeClient(info(ide.port), { backoffMs: 20 });
  client.connect();
  await new Promise<void>((resolve, reject) => {
    const t = setTimeout(() => reject(new Error("connect timeout")), 3000);
    client.onStateChange((s) => { if (s === "connected") { clearTimeout(t); resolve(); } });
  });
  const pi = fakePi();
  setupInterception(pi as any, client, new SettingsCache(), [normalizePath(dir)]);

  const errors: string[] = [];
  const agent = new Agent({
    streamFn: twoEditStream(path) as any,
    initialState: { model: fakeModel, tools: [createEditToolDefinition(dir) as any], systemPrompt: "test", messages: [] },
    toolExecution: "parallel",
    beforeToolCall: async ({ toolCall, args }: any, signal?: AbortSignal) => {
      const event = { type: "tool_call", toolName: toolCall.name, toolCallId: toolCall.id, input: args };
      const results = await pi.fire("tool_call", event, { cwd: dir, signal });
      const blocked = results.find((r: any) => r?.block);
      return blocked ? { block: true, reason: blocked.reason } : undefined;
    },
    afterToolCall: async ({ toolCall, args, result, isError }: any) => {
      if (isError) errors.push(String(result?.content?.[0]?.text ?? "error"));
      await pi.fire("tool_result", { toolName: toolCall.name, input: args, content: result?.content, isError }, { cwd: dir });
      return undefined;
    },
  });
  try {
    await agent.prompt("apply both edits");
    await agent.waitForIdle();
    return { diffs: ide.diffs, disk: readFileSync(path, "utf8"), errors };
  } finally {
    client.close();
    await ide.close();
    rmSync(dir, { recursive: true, force: true });
  }
}

test("real pi pipeline: second same-file diff sees the first approved edit; both apply natively", async () => {
  const { diffs, disk, errors } = await runPipeline(false);
  assert.deepEqual(errors, [], "no native tool errors");
  assert.equal(diffs.length, 2, "both edits reviewed");
  assert.equal(diffs[0].new_file_contents, "ONE\ntwo");
  assert.equal(diffs[1].new_file_contents, "ONE\nTWO", "second review builds on the first approval");
  assert.equal(disk, "ONE\nTWO", "pi wrote both approved edits");
});

test("real pi pipeline: hand-edited second diff applies against post-first-write disk", async () => {
  const { diffs, disk, errors } = await runPipeline(true);
  assert.deepEqual(errors, [], "whole-file replacement must match natively");
  assert.equal(diffs.length, 2);
  assert.equal(disk, "ONE\nTWO-HAND", "hand edit landed");
});