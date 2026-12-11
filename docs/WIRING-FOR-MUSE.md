# Wiring spec for Muse (debugging) — NovaPhone ⇄ Powers terminal

Paste-ready instructions. Do exactly this, nothing more. Goal:
NovaPhone's chat terminal door defaults to the real PC Powers
terminal (through the in-app Powers pane), with on-device Linux
as fallback only. PC side is ALREADY DONE — do not redo it.

## Already done on PC (do not change)

- Powers terminal REPL: `nova-powers.mjs` (Hermes-look banner,
  cyan `?` prompt, no proactive lines — `nova-omega.mjs`
  `proactiveReport` is silent).
- Term-sync server `:17656` (`nova-term-sync.mjs`): 
  - `GET /term/state?since=<n>` header `x-nova-term-token: <token>`
    → `{total, lines[]}` (ANSI-stripped terminal output ring buffer, cap 600)
  - `POST /term/input {line}` same header → runs the line in the
    ONE PC Powers session (`handleInput`); `exit` refused remotely.
  - Token file: `~/.nova-cli/term-token.txt` (PC user home).
- Web UI server `:17660` (`nova-powers-ui.mjs`):
  - `POST /api/session` → `{id}`; `POST /api/session/resume {sessionId}`
  - `POST /api/chat {sessionId,text,images,roundLimit,model,level}` → `{answer, actions[]}`
  - `GET /api/events?sessionId=` SSE `task` events:
    `{type:'progress'|'tool'|'delta'|'error', ...}`
  - `GET /api/settings` (same-origin or Origin `null`) →
    `{model, provider, progressWindow, mcp{name,url,protocol,enabled}, voice|null, keys:'Harlem'}`
    Sources: `~/.nova-cli/config.json` (ModelOR/Provider),
    `PROACTIVE-PREFERENCES.md` window regex,
    `nova-powers-mcp-connection.json` + `nova-powers-mcp-enabled` file.
  - `GET /api/term-token` same-origin (or Origin `null`) → `{token}`
    (403 when env `NOVA_NO_TERM_TOKEN=1`, i.e. public-funnel mode).
  - `POST /api/phone-steps {text, kind?}` header `x-nova-term-token`
    → rebroadcasts `{type:'phone-step', source:'phone', text, kind, at}`
    to every SSE session; stored last 200. `GET /api/phone-steps` → last 50.
  - Origin guard allows `null` (file:// pane) and same-host origins.
- HTML (`nova-powers.html`, served at `:17660`, also bundled as
  APK asset): chat wired (session/chat/SSE), right panel live-only
  (PC events + `phone-step` events render as Phone steps),
  Settings rows load from `/api/settings`, terminal sheet posts
  to `http://<novaTermHost>:17656` where host =
  `window.__NOVA_PC_HOST__` || page hostname || saved `novaPcHost`.

## Phone side — what to wire (native, from zip source tree)

Source: `combine-build/tree/project/` in nova-combine-source.zip
(manifest vc254/15.5.161, alias AFTER target — keep that order;
target `.NovaPowersPaneActivity` declared before alias
`.NovaMainActivity`, do NOT reorder back).

### 1. Powers pane bridge (NovaPowersPaneActivity.kt)

Already present in source. ADD two things to its injected JS:
  a. `window.__NOVA_PC_HOST__ = "<pcHost>";` (the html's
     term-sync host derivation reads this).
  b. Fetch rewrite must also cover term-sync: the page builds
     absolute `http://<host>:17656/...` URLs itself via
     `novaTermHost()`, so (a) is sufficient — do not rewrite
     `:17656` URLs in the fetch wrapper.
  c. After page load, if `pcHost` extra present, also store it:
     `localStorage.setItem('novaPcHost', pcHost)`.
  Keep existing `/api/` → `http://<pcHost>:17660` fetch/EventSource
  rewrite unchanged. Fallback behaviour unchanged: no pcHost →
  relative calls fail → page preview/offline text. No fake runtime.

### 2. Nova chat terminal door → PC Powers terminal (the core change)

Find the chat brain's on-device command executor: search src for
the shell/proot/termux execution entry (start at `NovaLinux.kt`
and the chat tool runner it feeds; also search `proot`,
`termux-exec`, `exec(` install/dependency paths).

Wrap that ONE executor entry point:
  - If a paired PC host is configured (same pairing store the
    pane uses for `pcHost`, plus term token from PC
    `GET /api/term-token` at pair time, stored phone-side):
    send the command line as `POST http://<pcHost>:17656/term/input`
    with header `x-nova-term-token`, then poll
    `GET /term/state?since=<n>` until the command's output is
    complete (or timeout ~120s), and return that output as the
    tool result to chat. Echo/input lines in the buffer start
    with `? ` — skip them when collecting output.
  - Publish each step (starting command, tool running, output
    arrival, failure) to the right panel feed:
    `POST http://<pcHost>:17660/api/phone-steps`
    `{text, kind}` with term-token header.
  - If PC unreachable/timeout/refused: fall back to the existing
    on-device executor unchanged (Linux is fallback, NOT default).
    Chat behaviour, prompts, permissions otherwise untouched.
  - `exit`/`quit` lines never sent remotely (server refuses anyway).

### 3. Settings — publish voice so PC row goes live

Phone app prefs hold voice state (not in brain files today).
Publish it into shared brain sync: write key `voiceState`
(string) into `/sdcard/Nova/brain/shared-memory.json` on change
(same memWrite pattern PC uses), so `/api/settings` can return
it non-null later. Until then PC row shows preview "Settling" —
leave naming as-is. Do NOT invent other settings; model /
progress-window / MCP rows already mirror phone sources PC-side.

### 4. Manifest + build

- Keep zip manifest order: `.NovaPowersPaneActivity` activity
  FIRST, `.NovaMainActivity` activity-alias AFTER it
  (alias-first is the vc158 install failure:
  INSTALL_PARSE_FAILED_MANIFEST_MALFORMED).
- Build with the tree's `build.sh` (path-portable):
  toolchain `~/workspace/nova-apk/toolchain` (WSL),
  `NOVA_KEYSTORE=<nova-lineage-2026.jks>`,
  `NOVA_KS_PASS/NOVA_KEY_PASS` from `nova-lineage-2026.pass`
  (strip CR/LF), `NOVA_KEY_ALIAS=nova-lineage`.
  project/assets/linux-payload.zip comes from the vc158 APK
  assets (868,247,161 bytes) — excluded from the zip on purpose.
- Install on this device: `pm install` from `/sdcard` is blocked
  (fuse context) — `cp` the APK to `/data/local/tmp/` first, then
  `pm install -r`. Downgrade vs installed vc251 needs uninstall
  first (data loss — only with Harlem's explicit say-so).

## Verify (in order, report each)

1. PC: `GET http://192.168.4.60:17660/api/settings` →
   model `meta/muse-ember`, window `06:30–21:30`, mcp enabled.
2. Phone pane (pcHost extra = PC LAN IP): chat send → real reply;
   right panel shows PC step; open terminal sheet → `help` →
   real CLI doors output (not preview text).
3. Phone steps: trigger any chat tool step → right panel in the
   web page shows a Phone step within ~2s (check
   `GET /api/phone-steps` contains it).
4. PC down test: stop Powers → chat terminal command falls back
   to on-device executor; chat itself still works.
5. Basically: term token only from pairing, never hardcode;
   key/pass files never committed (combine .gitignore covers).
