# Powers terminal sync (PC side)

`nova-term-sync.mjs` (copied from Nova-Powers-Terminal-UI-Edit)
is the PC endpoint the phone app's terminal pane talks to.

Wiring into `nova-powers.mjs` (3 small edits, not yet applied):

1. Ring buffer in `desktopLog` (line 5): push ANSI-stripped
   `format(...args)` text into `termBuffer` (cap 600) before
   the sink/console branch; export `termLinesSince(since)`.
2. Import: `import { startNovaTermSync } from './nova-term-sync.mjs';`
3. In the main guard after the readline is created:
   `startNovaTermSync({ runLine: (line) => handleInput(line, rl), termLinesSince })`
   and log the URL + token file location.

Contract: see `packages/protocol/protocol.json`
(GET /term/state?since=N, POST /term/input {line},
header x-nova-term-token, port 17656).
`exit`/`quit` refused remotely — the synced session stays up.
