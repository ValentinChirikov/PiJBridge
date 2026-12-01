# pi-ide — Pi extension for the Pi IDE Bridge

Gives [pi](https://github.com/earendil-works/pi) a first-class IDE experience when it runs
inside a JetBrains terminal with the **Pi IDE Bridge** plugin installed: IDE diff review of
every edit, live selection context, diagnostics, file tools, and `@file#Lx-y` references.

**Zero runtime dependencies.** Uses Node ≥ 22's built-in `WebSocket`. `typebox`, `ws`,
`typescript`, and the pi package are dev-only (tests/typecheck); inside pi the `typebox` and
pi imports are host-mapped.

## Install

Copy this directory to the global extensions folder:

```bash
cp -r pi-extension ~/.pi/agent/extensions/pi-ide
```

…or load it directly for a quick test:

```bash
pi -e /path/to/pi-extension/src/index.ts
```

The extension is **inert** unless `PI_IDE_PORT` is in the environment — i.e. pi was launched
from the IDE's built-in terminal (Ctrl+Esc or the toolbar button). Outside the IDE it
registers nothing and intercepts nothing.

## What it does

- Registers 8 native tools: `openDiff`, `openFile`, `open_files`, `close_tab`,
  `get_all_opened_file_paths`, `getDiagnostics`, `reformat_file`, `get_current_selection`.
- Intercepts pi's built-in `edit`/`write` (when diff review mode is `intercept`) and routes
  them through the IDE diff viewer. **pi stays the single writer** — the IDE shows a preview;
  Apply lets pi write the approved content, Reject blocks the call.
- Injects the live editor selection into the next prompt (only when it changed).
- Ctrl+Alt+K in the IDE pastes `@rel/path#Lx-y` into pi's input.
- `/ide` command: status, `/ide reconnect`, `/ide setup-mcp [url]`.

## `/ide` command

- `/ide` — connection state, port, IDE name, diff review mode.
- `/ide reconnect` — re-establish the bridge connection.
- `/ide setup-mcp [url]` — with confirmation, add the optional `intellij-index` MCP server to
  the project `mcp.json` (default `http://127.0.0.1:29170/index-mcp/streamable-http`), then
  run `/reload`. Never a hard dependency.

## Development

```bash
npm install
npm test        # node --experimental-strip-types --test
npm run check   # tsc --noEmit
```