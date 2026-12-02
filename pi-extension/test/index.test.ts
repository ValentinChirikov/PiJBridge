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