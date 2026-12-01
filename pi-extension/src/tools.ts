import { Type, type TSchema } from "typebox";
import type { ExtensionAPI } from "@earendil-works/pi-coding-agent";
import type { BridgeClient } from "./client.ts";
import type { SettingsCache } from "./settings.ts";

export const TOOL_NAMES = [
  "openDiff",
  "openFile",
  "open_files",
  "close_tab",
  "get_all_opened_file_paths",
  "getDiagnostics",
  "reformat_file",
  "get_current_selection",
] as const;

type ToolName = (typeof TOOL_NAMES)[number];

const DESCRIPTIONS: Record<ToolName, string> = {
  openDiff: "Open a diff in the IDE diff viewer with Apply/Reject. Blocks until the user acts.",
  openFile: "Open a file in the IDE, optionally selecting a text range.",
  open_files: "Open multiple files in the IDE by absolute path.",
  close_tab: "Close an IDE editor tab by tab name or file path (active tab if omitted).",
  get_all_opened_file_paths: "List the absolute paths of files currently open in the IDE.",
  getDiagnostics: "Get IDE diagnostics (errors/warnings) for a file or the whole project.",
  reformat_file: "Reformat a file in the IDE.",
  get_current_selection: "Get the editor's current selection (text, file, range).",
};

const SCHEMAS: Record<ToolName, TSchema> = {
  openDiff: Type.Object({
    old_file_path: Type.String(),
    new_file_path: Type.String(),
    new_file_contents: Type.String(),
    tab_name: Type.String(),
    writeOnApply: Type.Optional(Type.Boolean()),
  }),
  openFile: Type.Object({
    filePath: Type.String(),
    preview: Type.Optional(Type.Boolean()),
    startText: Type.Optional(Type.String()),
    endText: Type.Optional(Type.String()),
    selectToEndOfLine: Type.Optional(Type.Boolean()),
    makeFrontmost: Type.Optional(Type.Boolean()),
  }),
  open_files: Type.Object({ paths: Type.Array(Type.String()) }),
  close_tab: Type.Object({ tab_name: Type.Optional(Type.String()) }),
  get_all_opened_file_paths: Type.Object({}),
  getDiagnostics: Type.Object({ uri: Type.Optional(Type.String()) }),
  reformat_file: Type.Object({ filePath: Type.String() }),
  get_current_selection: Type.Object({}),
};

/** Register the 8 native bridge tools, proxying each to the IDE over JSON-RPC. */
export function registerBridgeTools(pi: ExtensionAPI, client: BridgeClient, settings: SettingsCache): void {
  client.onNotification((method, params) => {
    if (method === "settings_changed") settings.apply(params);
  });

  for (const name of TOOL_NAMES) {
    pi.registerTool({
      name,
      label: name,
      description: DESCRIPTIONS[name],
      parameters: SCHEMAS[name],
      async execute(_toolCallId, params, signal) {
        // Execute-time guard (not unregister) so live mode switches stay safe.
        if (name === "openDiff" && settings.current.diffReviewMode === "off") {
          return {
            content: [{ type: "text", text: "openDiff is disabled in IDE settings" }],
            details: {},
            isError: true,
          };
        }
        try {
          const result: any = await client.request(name, params, signal);
          return { content: result.content, details: {}, isError: result.isError === true };
        } catch (e) {
          const message = e instanceof Error ? e.message : String(e);
          return { content: [{ type: "text", text: `IDE bridge: ${message}` }], details: {}, isError: true };
        }
      },
    });
  }
}