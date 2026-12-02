# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
The IntelliJ plugin (`ide-plugin`) and the pi extension (`pi-extension`) are released
together under a single version.

**Release rule:** every change bumps the version per SemVer (breaking → MAJOR, feature →
MINOR, fix → PATCH) in both `ide-plugin/build.gradle.kts` and `pi-extension/package.json`,
adds a section below, and updates `changeNotes` in `build.gradle.kts`. Unreleased work may
fold into the upcoming version; once released, the next change bumps again.

## [0.2.5] - 2026-12-02

### Fixed
- Newer-IDE deprecations (invisible to the 242-floor verifier, flagged by Marketplace):
  - Terminal shell path: `TerminalLocalOptions` on 2025.2+, legacy provider on 2024.2–2025.1
    (reflective version-compat accessor).
  - Daemon restart: reason-arg `restart(PsiFile, reason)` on 2025.x, `restart(PsiFile)` on
    2024.2 (reflective shim; no common non-deprecated overload exists across the range).
  - Toolbar action availability: Terminal tool-window registration check instead of the
    deprecated `PluginDescriptor.isEnabled()` (also avoids internal `PluginSet` API whose
    static-ness changed between 242 and 253).
- Verified against both IC 2024.2.5 and IU 2025.3.4: Compatible on both. One deprecated-API
  notice remains on 2025.2+: the `LocalTerminalCustomizer` override, whose replacement
  (Eel-based) API does not exist on the 2024.2 floor; the platform still invokes it.

### Changed
- Release verification now includes the local newer IDE (`-Ppijbridge.idePath`) — the
  242-floor verifier alone cannot see deprecations introduced in later platforms.

## [0.2.4] - 2026-12-02

### Fixed
- Startup no longer shows modal dialogs: the extension install/update offer is a non-blocking
  notification with an Install/Update action; unmanaged installs route to Settings for review.
  Fixes the Marketplace automated check timing out on a startup dialog (and the accompanying
  trial-widget assertion failure in the same blocked run).
- Removed the deprecated `HighlightSeverity.INFO` usage (dead branch); verifier reports zero
  deprecated usages.

### Changed
- Compatibility capped at `untilBuild 262.*` (2026.2.x, incl. 2026.2.5.1); floor remains 2024.2.

## [0.2.3] - 2026-12-02

### Fixed
- Review coverage: tool paths are resolved against the session cwd with pi's full input
  normalization (relative, `@`-prefixed, `~`, Git-Bash/MSYS drives, unicode spaces, `file://`
  URLs, UNC, drive roots), so no in-workspace edit can bypass the IDE diff.
- Edit previews mirror pi's native matching exactly: original-snapshot matching, fuzzy
  fallback (trailing whitespace, smart quotes, unicode dashes/spaces, NFKC), uniqueness and
  overlap rules; edits pi would reject pass through to its native error instead of previewing
  a false success.
- Same-file batches: the second review builds on the first approved content (pi preflights
  sibling calls before writing); hand-edited diffs apply natively afterwards. Projections are
  invalidated at run/session end so aborted batches cannot leak phantom content.
- Auto-approve: an installed auto-approve build is capability detection only; the diff bypass
  applies while the session is actively auto-approved, and ask-mode decisions restore review.
- Installer: populated un-stamped (manual/legacy) installs are never silently overwritten —
  explicit warning + backup first; per-file manifest verification distinguishes current,
  modified and incomplete installs; bundle file additions/removals/renames update cleanly and
  stale files are removed; installs are inter-process locked and rollback-safe; legacy
  migration conflicts (both dirs present, rename failure) are surfaced, never silent.
- Diff/request lifecycle: requests run in per-client scopes and die with their client;
  disconnect/cancellation at any point cleans up tabs, registry entries and bus connections;
  cancellation tombstones are bounded; client requests have deadlines (interactive diffs
  exempt); aborts send diff_cancel only for transmitted openDiff; invalid JSON-RPC frames get
  -32700/-32600/-32602 instead of silence.
- Startup is failure-atomic (bind before publishing discovery metadata, full rollback on
  failure); lockfiles publish atomically with owner-only permissions where supported.
- Honest tool results: diagnostics flag incomplete analysis on timeout, reformat timeouts
  return errors, `open_files` reports opened/failed paths, background `openFile` selects in the
  opened file's editor (or errors) instead of silently no-oping.
- Settings: extension checks/updates run off the EDT with the update button disabled while
  working; the bind-all toggle rebinds the server reusing port+token so running pi sessions
  survive; the diff extension only touches Pi-owned diffs.
- IDE error "Do not perform a synchronous refresh under read lock" when resolving files
  (refresh now runs outside the read action).
- Selection context reinjects when the same text is selected at a different range;
  `/ide setup-mcp` preserves invalid mcp.json instead of replacing it.

### Changed
- Dev dependency on `@earendil-works/pi-coding-agent` comes from the npm registry (no
  machine-local paths); `runLocalIde` reads `pijbridge.idePath` / `PIJBRIDGE_IDE_PATH`.
- Released under the MIT license; distribution zip named `PiJBridge-<version>.zip`.

## [0.2.2] - 2026-12-02

### Changed
- IDE footer status tinted with the active pi theme's `accent` token via the cross-loader
  live-theme symbol (`globalThis[Symbol.for("@earendil-works/pi-coding-agent:theme")]`),
  falling back to plain text when unavailable; `theme.fg` self-resets so neighboring
  statuses are unaffected. Color is a snapshot at status-update time (a mid-session
  theme switch recolors on the next update).

## [0.2.1] - 2026-12-02

### Changed
- pi footer status shows the IDE product name directly (e.g. `IntelliJ IDEA`, `DataGrip`,
  `WebStorm`) instead of `IDE: <name>`. The name is supplied by the IDE via the bridge
  lockfile (`ApplicationNamesInfo.fullProductNameWithEdition`), never a static string;
  only the disconnected state keeps a prefix (`IDE: disconnected`).
- pi extension renamed `pi-ide` → `pijbridge` (package name and install dir
  `~/.pi/agent/extensions/pijbridge`); a one-time migration renames the legacy install
  dir preserving local edits and the hash stamp. The WebSocket route `/pi-ide` is
  protocol and stays unchanged.
- Plugins-manager Overview rewritten as structured HTML: intro, feature bullet list,
  companion-extension note, "More about PiJBridge" home link, italic disclaimer.

## [0.2.0] - 2026-12-02

### Added
- Settings toggle **"Skip IDE diff when pi-permission-system auto-approve is detected"**
  (`skipDiffForAutoApprove`, default on): in intercept mode the IDE diff is bypassed when
  pi-permission-system reports auto-approve at runtime (broadcasts / `--auto-approve` flag)
  or when an installed pi-permission-system build advertises `auto-approve` in its version.
- Settings panel warning about cursor/path-link flicker on the IDE's Reworked terminal
  engine, with workarounds: pi `showHardwareCursor: false`, Registry
  `terminal.generic.hyperlinks=false`, or the Classic terminal engine.
- This changelog, bundled into the plugin and viewable from
  Settings › Tools › Pi IDE Bridge ("View changelog").
- Settings panel "Permission system" row: shows the installed pi-permission-system version
  and offers one-click `pi install npm:@gotgenes/pi-permission-system` in a terminal tab
  (install or update); dialog with the command when no project is open.
- Non-affiliation disclaimer (settings panel, plugin description, README): the plugin author
  is not affiliated with or endorsed by the authors of suggested third-party packages.

### Changed
- Settings panel grouped into "Diff review" and "Known IDE issue: terminal flicker"
  sections; the flicker note now wraps to the dialog width instead of a fixed-width label.
- Plugin metadata: author/vendor set in plugin.xml (name + email, shown in the Plugins
  manager and Additional info); What's New change-notes cover the full 0.2.0 scope.
- Plugin renamed to **PiJBridge** (display name, settings page, notifications, dialogs);
  vendor url set to the plugin home <https://github.com/ValentinChirikov/PiJBridge>;
  build artifacts follow the name (`PiJBridge-<version>.zip`).
- Settings storage renamed to `PiJBridge.xml`; a one-time migration copies pre-rename
  `pi-ide-bridge.xml` on first launch (legacy file left untouched).

### Fixed
- Auto-approve defer now also recognizes `authorizerChain` grants (`authorizer_allowed`,
  e.g. permission-judge) — previously only the `--auto-approve`/command-toggle resolution
  (`auto_approved`) skipped the IDE diff, so judge-only sessions still opened every diff.
  Forwarded (served) grants still do not count.
- `prompt_unanswered` (a human was prompted and nobody answered) now cancels the defer.
- Toolbar/action icons match the platform New UI icons: palette changed from the old UI grays
  (#6E6E6E/#AFB1B3) to the expui toolbar literals (#6C707E light / #CED0D6 dark), redrawn as
  1px strokes on half-pixel centers (previously 1.4–1.5px filled stems on fractional
  coordinates, which rendered fainter and softer than neighboring icons).

## [0.1.0] - 2026-12-01

### Added
- Initial Pi IDE Bridge: JSON-RPC 2.0 over WebSocket bridge between the IntelliJ plugin
  and the pi extension (no MCP SDK layer).
- IDE diff review for pi `edit`/`write` (modes: intercept / tool-only / off) with the
  single-writer invariant; diff tab closes on Apply/Reject.
- Defer IDE diff when pi-permission-system auto-approve is active (runtime broadcasts
  plus the `--auto-approve` launch flag).
- Launch pi in the IDE terminal with bridge env injection (terminal customizer plus
  shell-appropriate command prefix fallback).
- Classic-engine file-path hyperlinks (`path[:line[:col]]` opens the editor).
- Selection and diagnostics context sharing; at-mention targeting with
  most-recent-connected-client fallback.
- Bundled pi extension with auto-install/update on startup, version status and an
  update button in the settings panel.