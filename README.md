# PiJBridge

Plugin home: <https://github.com/ValentinChirikov/PiJBridge>

Give the **pi** coding agent a first-class JetBrains IDE experience: launch pi in the IDE
terminal, review every pi edit in the IDE diff viewer, share live selection and diagnostics,
insert `@file#Lx-y` references with a shortcut, and click file paths in terminal output.

## Components

| Path | What it is |
|------|------------|
| `ide-plugin/` | Kotlin IntelliJ plugin (`dev.etsys.pijbridge`). Runs a per-project Ktor WS server, tool handlers, diff viewer, terminal env injection, settings panel. |
| `pi-extension/` | TypeScript pi extension (`pijbridge`). Zero runtime deps. Registers 8 tools, intercepts edit/write into IDE diff review, injects selection context. |
| `docs/superpowers/` | Design spec, implementation plan, terminal-spike notes. |
| `scripts/` | Node smoke/watch tooling for the bridge. |

## How it works

```
IntelliJ IDE ── Ktor WS server  ws://127.0.0.1:<port>/pi-ide?token=<authToken>
   │  JSON-RPC 2.0: requests in, notifications out
   ▲
   │  WebSocket (Node 22 built-in)
pi process ── pijbridge extension
   Discovery: PI_IDE_PORT env only → ~/.pi/ide/<port>.lock (no scanning)
```

- The IDE injects `PI_IDE_PORT` / `PI_IDE_INTEGRATION` into its terminals and writes a
  lockfile with the auth token + workspace folders.
- The extension activates **only** when `PI_IDE_PORT` is present (pi launched in the IDE
  terminal) and connects to that IDE and no other.
- Edit interception uses `openDiff` **preview mode** (`writeOnApply:false`): the IDE never
  writes; pi remains the single writer. Apply lets pi write the approved content; Reject
  blocks the call with a model-visible reason.

## Build & install

### IDE plugin

```bash
cd ide-plugin
./gradlew buildPlugin          # zip in build/distributions/
./gradlew runLocalIde -Ppijbridge.idePath="C:/Program Files/JetBrains/IntelliJ IDEA 2025.3.4"
                               # sandbox against a local IDE; the path can also live in
                               # ~/.gradle/gradle.properties (pijbridge.idePath=...) or PIJBRIDGE_IDE_PATH
```

Install the zip via *Settings › Plugins › ⚙ › Install Plugin from Disk…*. Requires IntelliJ
Platform 242+ (built against IC 2024.2.5; runs on 2025.3).

### pi extension

```bash
cp -r pi-extension ~/.pi/agent/extensions/pijbridge
# or: pi -e /path/to/pi-extension/src/index.ts
```

Then launch pi from the IDE terminal (Ctrl+Esc or the toolbar **pi** button). See
`pi-extension/README.md` for details.

## Settings

*Settings › Tools › PiJBridge*: pi command, **diff review mode** (Intercept edits /
Tool only / Off), share selection, share diagnostics, bind-all-interfaces, hide toolbar
button. Changes are pushed live to connected pi sessions.

## Verification tooling

```bash
node scripts/smoke-bridge.mjs <method> ['<paramsJson>'] [--cancel-after <ms>]
node scripts/watch-bridge.mjs                 # print every push notification
node scripts/diff-two-client-test.mjs         # per-client diff_cancel isolation
```

## Tests

```bash
cd ide-plugin && ./gradlew test       # Kotlin unit tests (JSON-RPC, paths, lockfile, WS server, file-link regex)
cd pi-extension && npm test           # TS unit tests (discovery, client, tools, context, interception)
```

## Notes & limitations

- File-path hyperlinks are **classic-terminal-engine only** in v1 (the Reworked 2025 engine
  exposes no public hyperlink-filter API). Launch, env injection, the bridge, and edit
  interception all work in the Reworked engine.
- The optional `intellij-index` MCP server is a companion, never a dependency
  (`/ide setup-mcp`).

## Disclaimer

The author of PiJBridge is in no way affiliated with, related to, or endorsed by the
authors of any third-party packages suggested by this plugin (including
`@gotgenes/pi-permission-system`). Install suggestions are provided for convenience only;
review any package before installing it.

## License

[MIT](LICENSE) © 2026 Valiantsin Chyrykau
