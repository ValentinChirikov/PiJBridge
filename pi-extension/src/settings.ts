import type { BridgeClient } from "./client.ts";

export interface BridgeSettings {
  diffReviewMode: "intercept" | "tool-only" | "off";
  skipDiffForAutoApprove: boolean;
  shareSelection: boolean;
  shareDiagnostics: boolean;
}

/** Live mirror of the IDE settings. Defaults match the spec (intercept on). */
export class SettingsCache {
  current: BridgeSettings = { diffReviewMode: "intercept", skipDiffForAutoApprove: true, shareSelection: true, shareDiagnostics: true };

  async refresh(client: BridgeClient): Promise<void> {
    try {
      this.apply(await client.request("get_settings"));
    } catch {
      /* keep defaults when the bridge is unreachable */
    }
  }

  apply(s: unknown): void {
    if (!s || typeof s !== "object") return;
    const o = s as Record<string, unknown>;
    if (o.diffReviewMode === "intercept" || o.diffReviewMode === "tool-only" || o.diffReviewMode === "off") {
      this.current.diffReviewMode = o.diffReviewMode;
    }
    if (typeof o.skipDiffForAutoApprove === "boolean") this.current.skipDiffForAutoApprove = o.skipDiffForAutoApprove;
    if (typeof o.shareSelection === "boolean") this.current.shareSelection = o.shareSelection;
    if (typeof o.shareDiagnostics === "boolean") this.current.shareDiagnostics = o.shareDiagnostics;
  }
}