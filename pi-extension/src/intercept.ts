import { existsSync, readFileSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";
import { isToolCallEventType, type ExtensionAPI } from "@earendil-works/pi-coding-agent";
import type { BridgeClient } from "./client.ts";
import type { SettingsCache } from "./settings.ts";
import { resolvePath, isInsideWorkspace, workspaceRelative, pathKey } from "./paths.ts";
import { PermissionGate, versionHasAutoApprove } from "./permissions.ts";
import { previewEdits } from "./edit-match.ts";

/** Mirror pi's normalization: strip BOM, CRLF and lone CR -> LF so review engages on
 * Windows (autocrlf) files. pi itself preserves untouched lines' endings on write. */
function toLF(s: string): string {
  return s.replace(/^\uFEFF/, "").replace(/\r\n/g, "\n").replace(/\r/g, "\n");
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
 * Batch note: pi preflights ALL sibling tool_call hooks before executing any native
 * write (parallel pipeline). A per-file lock serializes reviews, and approved content
 * is projected per path so the second same-file diff sees the first approved change;
 * tool_result clears the projection once pi's native write has run.
 */
export function setupInterception(
  pi: ExtensionAPI,
  client: BridgeClient,
  settings: SettingsCache,
  workspaceFolders: string[],
): void {
  const fileLocks = new Map<string, Promise<unknown>>();
  // Approved-but-not-yet-written content per resolved path (same-file batch projection).
  const projected = new Map<string, string>();

  pi.on("tool_result", async (event: any, ctx: any) => {
    if (event?.toolName !== "write" && event?.toolName !== "edit") return;
    projected.delete(pathKey(resolvePath(event.input?.path ?? "", ctx?.cwd ?? process.cwd())));
  });
  // Blocked/aborted calls never fire tool_result (pi emits immediate results), so an
  // approved projection could leak past an aborted batch — clear at run/session end.
  pi.on("agent_end", async () => { projected.clear(); });
  pi.on("session_start", async () => { projected.clear(); fileLocks.clear(); });

  // Defer to pi-permission-system when it is present and auto-approve covers own
  // asks (option A): it adjudicates edit/write itself, so no IDE diff is opened.
  // Session auto-approve comes from runtime broadcasts or the --auto-approve flag;
  // an installed 'auto-approve' build only signals presence/capability — ask mode
  // keeps IDE review. The IDE toggle (skipDiffForAutoApprove) gates the defer path.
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

    const key = pathKey(path);
    const prev = fileLocks.get(key) ?? Promise.resolve();
    const task = prev.then(() => interceptOne(event, ctx, isWrite, path));
    fileLocks.set(key, task.catch(() => {}));
    return task;
  });

  async function interceptOne(event: any, ctx: any, isWrite: boolean, path: string): Promise<any> {
    const key = pathKey(path);
    let base = projected.get(key);
    if (base === undefined) {
      let diskContent: string;
      if (existsSync(path)) {
        diskContent = readFileSync(path, "utf8");
      } else if (isWrite) {
        diskContent = "";
      } else {
        return; // edit on a missing file -> pass through
      }
      base = toLF(diskContent);
    }

    const proposed = isWrite
      ? toLF(event.input.content as string)
      : previewEdits(base, event.input.edits as any[]);
    if (proposed === null) return; // pi would reject -> pass through to its native error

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
        projected.set(key, finalText); // next same-file preview builds on this
        if (finalText !== proposed) {
          if (isWrite) event.input.content = finalText;
          else event.input.edits = [{ oldText: base, newText: finalText }];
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