import { test } from "node:test";
import assert from "node:assert/strict";
import { setupContext } from "../src/context.ts";
import { SettingsCache } from "../src/settings.ts";

function fakePi() {
  const handlers = new Map<string, Function[]>();
  return {
    on(event: string, handler: Function) {
      if (!handlers.has(event)) handlers.set(event, []);
      handlers.get(event)!.push(handler);
    },
    async fire(event: string, eventObj: any = {}, ctx: any = {}): Promise<any[]> {
      return Promise.all((handlers.get(event) ?? []).map((h) => h(eventObj, ctx)));
    },
  };
}

function fakeClient() {
  const notif: Function[] = [];
  const state: Function[] = [];
  return {
    onNotification(h: Function) { notif.push(h); },
    onStateChange(h: Function) { state.push(h); },
    notify(method: string, params: any) { for (const h of notif) h(method, params); },
    setState(s: string) { for (const h of state) h(s); },
  };
}

const sel = (text: string, filePath = "a.kt", s = 0, e = 2) => ({
  text, filePath, selection: { start: { line: s, character: 0 }, end: { line: e, character: 5 } },
});

function setup(shareSelection = true) {
  const pi = fakePi();
  const client = fakeClient();
  const settings = new SettingsCache();
  settings.current.shareSelection = shareSelection;
  setupContext(pi as any, client as any, settings);
  return { pi, client, settings };
}

const injected = (results: any[]) => results.find((r) => r?.message?.customType === "ide-selection");

test("first run injects selection with 1-based line range", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel("foo"));
  const res = injected(await pi.fire("before_agent_start"));
  assert.ok(res);
  assert.equal(res.message.content, "IDE selection in a.kt (lines 1-3):\nfoo");
  assert.equal(res.message.display, false);
});

test("identical second run does not inject", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel("foo"));
  await pi.fire("before_agent_start");
  const res = injected(await pi.fire("before_agent_start"));
  assert.equal(res, undefined);
});

test("changed selection injects again", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel("foo"));
  await pi.fire("before_agent_start");
  client.notify("selection_changed", sel("bar"));
  const res = injected(await pi.fire("before_agent_start"));
  assert.ok(res);
  assert.match(res.message.content, /bar/);
});

test("empty selection never injects", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel(""));
  const res = injected(await pi.fire("before_agent_start"));
  assert.equal(res, undefined);
});

test("shareSelection=false never injects", async () => {
  const { pi, client } = setup(false);
  client.notify("selection_changed", sel("foo"));
  const res = injected(await pi.fire("before_agent_start"));
  assert.equal(res, undefined);
});

test("at_mentioned pastes @rel#Lstart-end with trailing space", async () => {
  const { pi, client } = setup();
  const pasted: string[] = [];
  const ctx = { ui: { pasteToEditor: (t: string) => pasted.push(t), notify: () => {} } };
  await pi.fire("session_start", {}, ctx);
  client.notify("at_mentioned", { filePath: "src/a.kt", lineStart: 3, lineEnd: 9 });
  assert.deepEqual(pasted, ["@src/a.kt#L3-9 "]);
});

test("at_mentioned single line uses #L<n>", async () => {
  const { pi, client } = setup();
  const pasted: string[] = [];
  const ctx = { ui: { pasteToEditor: (t: string) => pasted.push(t), notify: () => {} } };
  await pi.fire("session_start", {}, ctx);
  client.notify("at_mentioned", { filePath: "src/a.kt", lineStart: 5, lineEnd: 5 });
  assert.deepEqual(pasted, ["@src/a.kt#L5 "]);
});

test("at_mentioned without UI falls back to notify", async () => {
  const { pi, client } = setup();
  const notified: string[] = [];
  const ctx = { ui: { notify: (t: string) => notified.push(t) } }; // no pasteToEditor
  await pi.fire("session_start", {}, ctx);
  client.notify("at_mentioned", { filePath: "src/a.kt", lineStart: 3, lineEnd: 9 });
  assert.deepEqual(notified, ["@src/a.kt#L3-9 "]);
});

test("whole-line selection header does not overshoot the line range", async () => {
  const { pi, client } = setup();
  // ends at column 0 of line 9 (0-based) -> last selected line is 8 -> header lines 3-9
  client.notify("selection_changed", { text: "foo", filePath: "a.kt", selection: { start: { line: 2, character: 0 }, end: { line: 9, character: 0 } } });
  const res = injected(await pi.fire("before_agent_start"));
  assert.ok(res);
  assert.match(res.message.content, /lines 3-9\)/);
});

test("reconnect clears dedupe memory", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel("foo"));
  assert.ok(injected(await pi.fire("before_agent_start")));
  client.setState("connected"); // reconnect resets caches
  client.notify("selection_changed", sel("foo"));
  assert.ok(injected(await pi.fire("before_agent_start")), "same selection injects again after reconnect");
});
// ---- Task 7: dedupe includes the range (tofix #19) ----

test("identical text at a different range injects again with the updated range", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel("foo", "a.kt", 0, 2));
  assert.ok(injected(await pi.fire("before_agent_start")));
  client.notify("selection_changed", sel("foo", "a.kt", 5, 7));
  const res = injected(await pi.fire("before_agent_start"));
  assert.ok(res, "same text at a new location must reinject");
  assert.match(res.message.content, /lines 6-8\)/);
});

test("identical text at the same range still dedupes", async () => {
  const { pi, client } = setup();
  client.notify("selection_changed", sel("foo", "a.kt", 3, 5));
  assert.ok(injected(await pi.fire("before_agent_start")));
  client.notify("selection_changed", sel("foo", "a.kt", 3, 5));
  assert.equal(injected(await pi.fire("before_agent_start")), undefined);
});
