import { existsSync, readFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import { isToolCallEventType, type ExtensionAPI } from "@earendil-works/pi-coding-agent";
import type { BridgeClient } from "./client.ts";
import type { SettingsCache } from "./settings.ts";
import { resolvePath, isInsideWorkspace, workspaceRelative } from "./paths.ts";
import { PermissionGate, versionHasAutoApprove } from "./permissions.ts";

/**
 * Sequential in-memory replace; each oldText must occur exactly once at apply time.
 * Returns null on any mismatch (stale edit input -> pass through to pi's native error).
 */
/** Mirror pi's edit matching: strip BOM and normalize CRLF -> LF so review engages on
 * Windows (autocrlf) files. pi itself preserves untouched lines' endings on write. */
function toLF(s: string): string {
  return s.replace(/^\uFEFF/, "").replace(/\r\n/g, "\n");
}

export function applyEditsInMemory(content: string, edits: { oldText: string; newText: string }[]): string | null {
  let result = content;
  for (const { oldText, newText } of edits) {
    const first = result.indexOf(oldText);
    if (first < 0) return null;
    if (result.indexOf(oldText, first + 1) >= 0) return null; // duplicate occurrence
    result = result.slice(0, first) + newText + result.slice(first + oldText.length);
  }
  return result;
}

/** Agent dir mirrors pi: PI_CODING_AGENT_DIR override, else ~/.pi/agent. */
function agentDir(): string {
  return process.env.PI_CODING_AGENT_DIR || join(homedir(), ".pi", "agent");
}

/** True when an installed pi-permission-system build advertises auto-approve in its version. */
export function detectAutoApproveBuild(dir: string = agentDir()): boolean {
  for (const name of ["@gotgenes/pi-permission-system", "pi-permission-system"]) {
    try {
      const pkg = JSON.parse(readFileSync(join(dir, "npm", "node_modules", name, "package.json"), "utf8"));
      if (versionHasAutoApprove(pkg.version)) return true;
    } catch { /* not installed / unreadable -> next candidate */ }
  }
  return false;
}

/**
 * Route pi's built-in edit/write through the IDE diff viewer (preview mode). pi stays the
 * single writer: the IDE never writes in intercept mode; on Apply we mutate event.input so
 * pi writes exactly the approved content. Reject blocks; bridge failure/abort passes through.
 *
 * Batch note: pi preflights sibling tool_calls sequentially, so a pending diff pauses the
 * whole batch (one review at a time — desired). We additionally serialize per file so two
 * edits to the same file in one batch diff against post-apply disk state.
 */
export function setupInterception(
  pi: ExtensionAPI,
  client: BridgeClient,
  settings: SettingsCache,
  workspaceFolders: string[],
): void {
  const fileLocks = new Map<string, Promise<unknown>>();

  // Defer to pi-permission-system when it is present and auto-approve covers own
  // asks (option A): it adjudicates edit/write itself, so no IDE diff is opened.
  // Presence/auto-approve comes from runtime broadcasts, the --auto-approve flag,
  // or an installed build whose version contains 'auto-approve'. The IDE settings
  // toggle (skipDiffForAutoApprove) gates the whole defer path.
  const gate = new PermissionGate();
  if (detectAutoApproveBuild()) gate.markAutoApproveBuild();
  pi.events?.on?.("permissions:ready", () => gate.markPresent());
  pi.events?.on?.("permissions:decision", (e: any) => gate.observe(e));

  pi.on("tool_call", async (event, ctx) => {
    const isWrite = isToolCallEventType("write", event);
    const isEdit = isToolCallEventType("edit", event);
    if (!isWrite && !isEdit) return;
    if (settings.current.diffReviewMode !== "intercept") return;
    if (client.state !== "connected") return;
    if (settings.current.skipDiffForAutoApprove && gate.shouldSkipDiff) return; // permission-system auto-approve adjudicates

    // Resolve relative paths and canonicalize dot segments BEFORE containment/disk access;
    // event.input.path stays untouched — pi resolves it natively against the same cwd.
    const path = resolvePath((event.input as any).path, ctx?.cwd ?? process.cwd());
    if (!isInsideWorkspace(path, workspaceFolders)) return;

    const prev = fileLocks.get(path) ?? Promise.resolve();
    const task = prev.then(() => interceptOne(event, ctx, isWrite, path));
    fileLocks.set(path, task.catch(() => {}));
    return task;
  });

  async function interceptOne(event: any, ctx: any, isWrite: boolean, path: string): Promise<any> {
    let diskContent: string;
    if (existsSync(path)) {
      diskContent = readFileSync(path, "utf8");
    } else if (isWrite) {
      diskContent = "";
    } else {
      return; // edit on a missing file -> pass through
    }

    const diskLF = toLF(diskContent);
    const proposed = isWrite
      ? toLF(event.input.content as string)
      : applyEditsInMemory(diskLF, (event.input.edits as any[]).map((e) => ({ oldText: toLF(e.oldText), newText: toLF(e.newText) })));
    if (proposed === null) return; // stale oldText -> pass through (Review Focus 1)

    const rel = workspaceRelative(path, workspaceFolders);
    try {
      const result: any = await client.request(
        "openDiff",
        {
          old_file_path: path,
          new_file_path: path,
          new_file_contents: proposed,
          tab_name: `${event.toolName}: ${rel}`,
          writeOnApply: false,
        },
        ctx?.signal,
      );
      const texts: string[] = (result.content ?? []).map((c: any) => c.text);
      if (texts[0] === "FILE_SAVED") {
        const finalText = toLF(texts[1] ?? "");
        if (finalText !== proposed) {
          if (isWrite) event.input.content = finalText;
          else event.input.edits = [{ oldText: diskLF, newText: finalText }];
        }
        return; // let pi write the approved content
      }
      if (texts[0] === "DIFF_REJECTED") {
        return { block: true, reason: "User rejected this change in the IDE diff viewer" };
      }
      return; // unknown result -> pass through
    } catch {
      return; // bridge failure / abort -> never block on it (Review Focus 2)
    }
  }
}