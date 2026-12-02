import type { ExtensionAPI } from "@earendil-works/pi-coding-agent";
import type { BridgeClient } from "./client.ts";
import type { SettingsCache } from "./settings.ts";

interface Selection {
  text: string;
  filePath: string;
  selection: { start: { line: number; character: number }; end: { line: number; character: number } };
}

/**
 * Selection context injection + at-mention paste.
 * Intentional simplification (do not "fix" later): diagnostics_changed is NOT cached
 * extension-side; getDiagnostics always queries the IDE live. The push is awareness-only.
 */
export function setupContext(pi: ExtensionAPI, client: BridgeClient, settings: SettingsCache): void {
  let latest: Selection | null = null;
  let lastInjectedKey: string | null = null;
  let ui: any = null;

  pi.on("session_start", async (_event, ctx) => {
    ui = ctx.ui;
  });

  client.onNotification((method, params) => {
    if (method === "selection_changed") {
      latest = params as Selection;
    } else if (method === "at_mentioned") {
      const ref = formatAtMention(params);
      if (ui && typeof ui.pasteToEditor === "function") ui.pasteToEditor(ref);
      else if (ui && typeof ui.notify === "function") ui.notify(ref, "info");
    }
  });

  // Selection/dedupe caches reset on reconnect.
  client.onStateChange((s) => {
    if (s === "connected") {
      latest = null;
      lastInjectedKey = null;
    }
  });

  pi.on("before_agent_start", async () => {
    if (!settings.current.shareSelection) return;
    if (!latest || !latest.text) return;
    const s0 = latest.selection.start;
    const e0 = latest.selection.end;
    const key = `${latest.filePath}\u0000${latest.text}\u0000${s0.line}:${s0.character}-${e0.line}:${e0.character}`;
    if (key === lastInjectedKey) return;
    lastInjectedKey = key;
    const s = latest.selection.start;
    const e = latest.selection.end;
    const startLine = s.line + 1;
    // A whole-line selection ends at column 0 of the next line; don't overshoot the range.
    const endLine = e.character === 0 && e.line > s.line ? e.line : e.line + 1;
    const content = `IDE selection in ${latest.filePath} (lines ${startLine}-${endLine}):\n${latest.text}`;
    return { message: { customType: "ide-selection", content, display: false } };
  });
}

function formatAtMention(p: any): string {
  const lines = p.lineStart === p.lineEnd ? `#L${p.lineStart}` : `#L${p.lineStart}-${p.lineEnd}`;
  return `@${p.filePath}${lines} `;
}