/**
 * Defers IDE diff review when pi-permission-system is present AND auto-approve
 * covers this session's own asks (option A). Auto-approve state is session-only
 * and absent from permission-system's public API, so it is inferred from the
 * `--auto-approve` launch flag plus `permissions:decision` broadcasts. Zero deps:
 * we only listen to broadcasts, never import the permission package.
 *
 * Disclosed caveat: a command-toggle-on before the first decision may let one
 * diff open (reactive lag); the argv flag anchors the launch case with no lag.
 */
export interface PermissionDecisionLike {
  resolution?: unknown;
  forwarding?: unknown;
}

/** Resolutions that mean a human was prompted ⇒ auto-approve is not covering own asks. */
const USER_PROMPT_RESOLUTIONS = new Set([
  "user_approved",
  "user_denied",
  "user_approved_for_session",
  "confirmation_unavailable",
]);

export class PermissionGate {
  private present = false;
  private autoApprove: boolean;

  constructor(argv: string[] = process.argv) {
    this.autoApprove = argv.includes("--auto-approve");
  }

  /** `permissions:ready` broadcast — permission-system is installed in this session. */
  markPresent(): void {
    this.present = true;
  }

  /** Feed a `permissions:decision` payload; self-correcting latch (defensive reads). */
  observe(event: PermissionDecisionLike | undefined): void {
    if (!event || typeof event !== "object") return;
    this.present = true; // any decision implies presence
    const resolution = typeof event.resolution === "string" ? event.resolution : "";
    if (resolution === "auto_approved") {
      // `forwarding` present ⇒ a served forwarded ask, not this session's own.
      if (event.forwarding == null) this.autoApprove = true;
    } else if (USER_PROMPT_RESOLUTIONS.has(resolution)) {
      this.autoApprove = false;
    }
    // policy_* / session_approved / infrastructure_auto_allowed carry no signal.
  }

  /** True when permission-system is present and auto-approve covers own asks. */
  get shouldSkipDiff(): boolean {
    return this.present && this.autoApprove;
  }
}
