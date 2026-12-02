import { CONFIG_DIR_NAME, type ExtensionAPI } from "@earendil-works/pi-coding-agent";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { discover } from "./discovery.ts";
import { BridgeClient } from "./client.ts";
import { SettingsCache } from "./settings.ts";
import { registerBridgeTools } from "./tools.ts";
import { setupContext } from "./context.ts";
import { setupInterception } from "./intercept.ts";

/** Footer status: the IDE product name itself (dynamic, from the bridge lockfile),
 *  tinted with the active pi theme's accent token when available; only the
 *  disconnected state keeps a prefix. */
export function ideStatusText(state: string, ideName: string, fg?: (token: string, text: string) => string): string {
  if (state !== "connected") return "IDE: disconnected";
  return fg ? fg("accent", ideName) : ideName;
}

/** The live theme instance pi shares across module loaders via globalThis (the exported
 *  `theme` proxy reads the same symbol). Semi-internal contract: fall back to plain text. */
function liveThemeFg(): ((token: string, text: string) => string) | undefined {
  const t = (globalThis as any)[Symbol.for("@earendil-works/pi-coding-agent:theme")];
  return t && typeof t.fg === "function" ? (token, text) => t.fg(token, text) : undefined;
}

/**
 * PiJBridge extension. Inert unless PI_IDE_PORT is in the environment (i.e. pi was
 * launched inside the IDE's terminal). The factory only registers tools/commands/handlers;
 * the socket is opened in session_start and closed in session_shutdown (no factory resources).
 */
export default function (pi: ExtensionAPI) {
  const info = discover();
  if (!info) return; // no env -> register nothing, intercept nothing

  const settings = new SettingsCache();
  const client = new BridgeClient(info);

  registerBridgeTools(pi, client, settings);
  setupContext(pi, client, settings);
  setupInterception(pi, client, settings, info.workspaceFolders);

  let ui: any = null;
  const updateStatus = (state: string) => {
    if (ui && typeof ui.setStatus === "function") {
      ui.setStatus("ide", ideStatusText(state, info.ideName, liveThemeFg()));
    }
  };
  client.onStateChange((s) => {
    updateStatus(s);
    if (s === "connected") void settings.refresh(client);
  });

  pi.on("session_start", async (_event, ctx) => {
    ui = ctx.ui;
    client.connect();
    updateStatus(client.state);
  });

  pi.on("session_shutdown", async () => {
    client.close(); // idempotent; a /reload rebinds a fresh instance
  });

  pi.registerCommand("ide", {
    description: "IDE bridge: status (default), reconnect, or setup-mcp [url]",
    handler: async (args, ctx) => {
      const sub = (args ?? "").trim();
      if (sub === "reconnect") {
        client.reconnect();
        ctx.ui.notify("Reconnecting to the IDE bridge…", "info");
        return;
      }
      if (sub === "setup-mcp" || sub.startsWith("setup-mcp ")) {
        await setupMcp(sub.slice("setup-mcp".length).trim(), ctx);
        return;
      }
      ctx.ui.notify(
        `IDE bridge: ${client.state} · port ${info.port} · ${info.ideName} · diff review: ${settings.current.diffReviewMode}`,
        "info",
      );
    },
  });

  async function setupMcp(urlArg: string, ctx: any): Promise<void> {
    const url = urlArg || "http://127.0.0.1:29170/index-mcp/streamable-http";
    const ok = await ctx.ui.confirm(
      "Set up IDE Index MCP?",
      `Add the intellij-index server (${url}) to this project's mcp.json?`,
    );
    if (!ok) return;
    const dir = join(ctx.cwd, CONFIG_DIR_NAME);
    const file = join(dir, "mcp.json");
    let config: any = {};
    if (existsSync(file)) {
      try {
        config = JSON.parse(readFileSync(file, "utf8"));
      } catch {
        ctx.ui.notify(`mcp.json is not valid JSON — left untouched: ${file}`, "error");
        return;
      }
      if (config === null || typeof config !== "object" || Array.isArray(config)) {
        ctx.ui.notify(`mcp.json root must be an object — left untouched: ${file}`, "error");
        return;
      }
    }
    if (!config.mcpServers || typeof config.mcpServers !== "object" || Array.isArray(config.mcpServers)) config.mcpServers = {};
    config.mcpServers["intellij-index"] = { url }; // preserve any other servers
    mkdirSync(dir, { recursive: true });
    writeFileSync(file, JSON.stringify(config, null, 2) + "\n");
    ctx.ui.notify("Added intellij-index to mcp.json — run /reload to load it.", "info");
  }
}