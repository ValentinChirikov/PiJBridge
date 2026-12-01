import { test } from "node:test";
import assert from "node:assert/strict";
import extension from "../src/index.ts";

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