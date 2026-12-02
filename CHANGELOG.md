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