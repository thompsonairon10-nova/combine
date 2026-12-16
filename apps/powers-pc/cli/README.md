[Adaptive runtime engineering record](ADAPTIVE-RUNTIME.md)

# Nova Powers CLI (Sister Terminal)

Nova-Powers is the PC-side brain/workshop for Nova: a terminal agent + web UI + MCP tool
server that runs on the owner's Windows PC, drives the PC (files, commands, browser,
apps, repos), talks to Nova phone over Tailscale, and can modify/repair its own source.

- **Default model (OpenRouter):** `z-ai/glm-5.3-flash` (code default; override via `ModelOR` in config or `--model`)
- **Reasoning level default:** `low` everywhere
- **Local model (optional):** Ollama `qwen3.5:4b` at `http://127.0.0.1:11434/v1` via `/local`
- **Context:** ~1M-token hard ceiling (980k budget), ~100k soft compression window, 100,000 stored turns

## Separation: computer vs. phone

This repo is the **computer side only**: the terminal agent, MCP tool
server and web UI that run on the owner's Windows PC (primary deployment,
`autostart/*.ps1`, bake/signing roads) and on a Mac copy built from the
identical source (launchd-supervised here). The phone app (`com.nova.agent`)
is a separate Android codebase in the separate **`nova`** repo — separate
build, signing, configs and credentials (this side: `~/.nova-cli/config.json`;
phone side: her vault). God modes are separate too: this side's opt-in is
`NOVA_GOD_MODE` / `"GodMode": true` in the computer config; the phone's is
the in-app Settings › Permissions toggle. The two sides meet only through
protocols — the NovaLink stream link, MCP (this server is tools-only; the
phone remains the assistant and active model, never switched by this
side's model choices), and the OpenCode link. No shared process or
filesystem: either side runs without the other. (`phone-vc251/` here is a
frozen reference snapshot of a few phone files only — the canonical phone
source is the `nova` repo.)

**Standing law — one source each, always push:** every component has
exactly one canonical source copy in its repo; duplicates and stale
snapshots are removed, and each verified change is committed and pushed
(Mac, Windows PC and phone copies all sync from the same `origin/main`).
Obsidian: open the machine's shared Nova vault (`~/NovaVault` on Mac —
symlinks to all three repos + the `~/.nova-cli` brain store; recreate
anywhere with `autostart/macos/setup-obsidian-vault.sh`. Free app, git is
the sync, the vault folder itself is local-only — never commit it.)

---

> Full build/fix history for this repo: [SESSION-HISTORY.md](SESSION-HISTORY.md)

## Quick start

Prereqs: Node.js 20+, `git`, (optional) Ollama, (optional) Tailscale for phone links.

Config lives at `~/.nova-cli/config.json` (never commit it):

```json
{
  "ApiKey": "<openrouter key>",
  "ApiBase": "https://openrouter.ai/api/v1",
  "ModelOR": "z-ai/glm-5.3-flash",
  "UseLocalModel": false,
  "LocalModel": "qwen3.5:4b",
  "LocalBase": "http://127.0.0.1:11434/v1",
  "GitHubToken": "<stored git credential, optional>"
}
```

Runtime key overrides (`--api-key`, `--level`, …) are never persisted. `/save` persists
provider/model selection only.

### God mode (always on, no toggle)

God mode is simply how she runs — there is no env var, config switch or
UI toggle for it. In the real runtime paths it leaves the MCP
`approved:true` gate in force for full-token callers and bypasses the dangerous-git block, and
shows as `GOD_MODE=on` in `--status` / `godMode:true` in MCP status. It
does **not** bypass the signing-key transfer block, secret redaction, or
the read-only MCP token's read-only limit — those fences stay in every mode.

Reasoning effort defaults to `low` unless `"Level": "high"` (or `medium`) is
set in `~/.nova-cli/config.json`; `--level`/`/level` override per session.

```powershell
# Terminal (agent + conversation)
node nova-powers.mjs --openrouter
node nova-powers.mjs --local            # local model instead
node nova-powers.mjs --chat "hello"     # one-off conversation, then exit
node nova-powers.mjs --models free      # list models and exit
node nova-powers.mjs --status           # provider/model/level + fallbacks

# Web UI (mouse picker, folded steps) — disabled by default
node nova-powers.mjs --ui               # or double-click Desktop "Nova-Powers UI.cmd"

# MCP tool server for Nova phone (also autostarted, see below)
node nova-powers-mcp.mjs start          # listens 127.0.0.1:17658
```

Smoke test (syntax of every `.mjs`, provider chain, `find_app`, MCP health):

```powershell
node smoke-test.mjs
```

---

## Models, levels, and the picker

Default model (OpenRouter, reasoning effort **low** unless you raise it):

| Role | Model id |
|---|---|
| Default | `z-ai/glm-5.3-flash` (code default) |

Selection order: runtime `--model`/`/model` → `ModelOR` in `~/.nova-cli/config.json`
→ code default above. There is no hardcoded fallback chain; an explicitly picked
model never silently switches.

Switching models — three surfaces, same underlying selection:

- **Terminal picker:** type `/models` (optionally `/models free|coder|gemini|claude`) →
  a picker window opens: **arrow keys / mouse click**, Enter to confirm, Esc to cancel.
  Easy picks ride first. `/pick <n>` + `/model <id|n|free>` also work.
- **Web UI picker:** click Easy-pick buttons or any row in the model list; OpenRouter/Local
  pills; Thinking pills (Low default). Selection applies to the next message.
- **MCP:** `nova_powers_models` lists options; `nova_powers_set_model {model, save}`
  changes the session or persistent default (approval-gated).
- `/level <low|medium|high>` sets the reasoning hint for the session. `/save` persists
  provider/model to config.

## Conversation vs. agent mode

- **Default: conversation.** Just talk — plain-text replies, no tools fired, thread remembered.
- Ask for a task (*run…, open…, pull up…, fix…*) and that one request auto-runs in agent mode.
- `/agent` locks task mode (every request may run tools). `/chat` locks conversation.
  `/chat <text>` is a one-off chat. `/mode` shows the current mode.

**Never-no rule + workaround loop (agent mode):** she never refuses a doable task. On a
wall (error, missing app/command, blocked tool) she tries another method, then researches
official docs → GitHub → YouTube → web and *applies* the workaround. If a reply still
refuses without trying anything, the loop auto-retries once with a pushback instruction.

## Steps, thoughts, and diffs

Agent runs render OpenCode-style, in terminal and web UI (web UI stays folded until clicked):

```
⏺ run_command node -v
  ⎿ ✓ v26.13.1 · 0.3s
```

- `⏺ tool args…` call lines, `⎿ ✓/✗` result lines with one-line summary + duration
- `✻ thinking …` plan lines
- File edits show colored diffs (`+` green, `−` red, `@@` cyan)

## Terminal look & busy behaviour (Nova theme)

The interactive terminal wears the Nova logo colours (deep-space navy,
electric blue, ice-cyan, violet) in a Hermes-style layout — this is the
PC terminal only; the phone APK app is untouched.

- **Boot panel:** `NOVA-POWERS` block banner across the top in the logo
  gradient, the real Nova logo (truecolour half-blocks from
  `../NovaBannerArt.ps1`, converted by `make-nova-logo-art.py` into
  `nova-logo-art.mjs`) in a bordered box at the left, and live
  Available Tools / MCP Servers / Available Skills beside it. Narrow
  terminals stack the box above the info instead of wrapping it.
- **Prompt & answers:** framed `›` prompt (rule above and below your
  line), dim-italic thinking ending `∴ Thought for Ns`, a `⬢ Nova`
  answer header between rules, then a run summary
  (`— 💻 first-command + N commands · 12.3s · ↓ ~tok tok —`) and a
  status line (`¶ session · ctx ~K/980K · [bar] % · ● live · ⏱ · ↑ t/s`).
  Token figures are estimates from character counts, marked `~`.
- **While she works** the prompt reads
  `⚡ › type to redirect this turn · Tab queues it for after`:
  - Sending a line **interrupts** the turn by default (tip shown once),
    aborts the running job/model call, prints
    `— interrupted · Ns · clock —`, then runs your line.
  - `/busy queue` — sent lines wait in the queue panel instead
    (`Queue · N queued · /queue list · Ctrl+R collapse`, Ctrl+R toggles).
  - `/busy steer` — sent lines inject at the next agent round boundary.
  - **Tab** while busy queues the typed line without sending it.
  - `/queue`, `/queue list`, `/queue clear`, `/queue add <text>`, `/stop`.
  - `/steer <text>` injects now; `/interrupt <text>` stops and runs now.
  - Ctrl+C while busy stops the turn; at the prompt it exits.
- **Everything is a `/` command:** `/theme [nova|classic|banner|logo]`,
  `/banner`, `/logo`, `/clear`, plus slash doors for every tool surface —
  `/phone`, `/debug`, `/pc`, `/browser`, `/app`, `/memory`, `/engine`,
  `/droid`, `/tools` (the plain-word shortcuts still work too). `/exit`
  leaves. `/help` lists them all.
- **Every tool and skill as a `/` command:** the individual tools run
  through the same executor the agent loop uses — `/run`, `/test`,
  `/verify`, `/rerun`, `/read`, `/window`, `/write`, `/edit`, `/ls`,
  `/glob`, `/grep`, `/parse`, `/doctor`, `/find`, `/launch`, `/open`,
  `/compile`, `/build`, `/install`, `/watch`, `/events`, `/git`,
  `/github`, `/download`, `/fetch`, `/search`, `/research`, `/learn`,
  `/skill <name>`, `/harvest`, `/image`, `/video`, `/document`,
  `/vault`, `/remember`, `/recall`, `/note`, `/forget`, `/delegate`,
  `/parallel`, `/swarm`, `/evolve`, `/clone`, `/plan`, `/todo`,
  `/selfheal`, `/syntax`, `/surgical`, `/diagnose`, `/audit`, `/ps`,
  `/kill`, `/screenshot`, `/apps`, `/adb`, `/workshop`, `/phonesource`,
  `/process`, `/debugger`, `/forge`. Pipe-delimited forms take several
  fields on one line (`/edit <path> | <old> | <new>`); `/help` shows the
  shapes. Skills load by name with `/skill <name>` (`/skills` lists).
- **Escape hatches:** `--classic` (or `NOVA_POWERS_CLASSIC=1`, or
  `NO_COLOR`) turns the theme off; piped/log output is always plain.
- **Windows Terminal colours:** merge `windows-terminal-profile.json`
  into your WT `settings.json` (one scheme + one `Nova Powers` profile)
  and open that tab for the logo-coloured terminal chrome itself.

## Tools (61 via MCP; same executor in terminal)

Discovery (no approval): `nova_powers_status`, `nova_powers_models`, `nova_powers_list_tools`

Read/search: `read_file`, `read_window`, `list_dir`, `glob`, `grep`, `parse_errors`,
`doctor`, `find_app`, `web_fetch`, `search_web`, `research_workaround`, `list_skills`,
`load_skill`, `diagnose_error`, `audit_code`, `last_run`, `debug_note`, `repo_events`

Commands/debug (approval): `run_command`, `debug_run`, `verify`, `rerun_last`,
`launch_terminal_app`, `install_repo`, `watch_repo`, `set_model`, `auto_learn`, `vault`

The MCP `verify` response is compact evidence for the phone: verdict, exit code,
timeout/cancel state, duration, working directory, log path, up to eight diagnostic
locations, and a bounded output tail. Large output is truncated while preserving
the useful ending; `nova-verification-evidence.mjs` owns this formatting and its
regression tests are in `tests/verification-evidence.test.mjs`. After changing the
MCP source, restart the MCP service before relying on the live phone handoff.

File changes (approval): `write_file`, `edit_file`

Browser/computer/apps (approval): `open_browser`, `browser`, `computer`, `app_forge`

Phone/device (approval): `adb_action`, `phone_debug`, `phone_link`, `phone_workshop`, `droid_phone`

Git/GitHub/memory/engines (approval when mutating): `git`, `github`, `memory`, `engine`,
`clone`, `learn`, `plan`, `delegate`

Build/fix/advanced (approval): `verify_syntax`, `surgical_edit`, `self_heal`,
`adversarial_swarm`, `evolve_tool`

Media/docs (approval): `generate_image`, `build_video`, `generate_document`,
`harvest_to_skill`, `sync_all_to_nova` (policy-blocked for secrets by design)

Wrapper (approval): `nova_powers_task` — multi-step PC task (`mode=workshop|chat|phone_help`)

Key tools:

- **`find_app <name>`** — searches PATH, per-app install folders, Program Files, and
  shortcuts; returns the real executable path(s). Always find before launching.
- **`launch_terminal_app <app>`** — opens interactive apps (hermes, opencode, REPLs) in
  their **own new console window** and returns immediately. Never use `run_command` for TUIs.
- **`install_repo <owner/name|url>`** — clones into `~/NovaCLI/repos/<name>`, installs
  npm/pip deps when detected (`install=none` to clone only).
- **`watch_repo`** — background poller (fetch + status + upstream) with change events
  via `repo_events`; lives while the process stays open.
- **`auto_learn <topic>`** — one call: searches official docs/GitHub/YouTube/web, fetches
  sources, synthesizes steps, **writes a verified skill** (`~/NovaCLI/skills/<name>.md`).
- **`vault`** — encrypted code/secret store (see Memory below).
- **`debug_run` / `verify` / `rerun_last` / `last_run` / `debug_note`** — logged runs,
  pass/fail verdicts, parsed `file:line` locations, session debug trail.
- **`git`** — safe wrapper (force-push/hard-reset/`clean -fdx` blocked unless
  `allowDangerous=true`); **`github`** — status/diff/branch/commit (exact files only),
  clone, repo list, visibility + repo-info via API token.

## Memory & vault (permanent, cross-session)

`SisterMind` (`nova-mind.mjs`), all under `~/.nova-cli/`:

| Layer | File | Notes |
|---|---|---|
| Live session | `memory/current-session.json` | every turn, written synchronously + atomically (tmp+rename) |
| Archived sessions | `memory/sessions.jsonl`, `memory/session-<id>.json` | previous session archived on next boot — even after a crash/shutdown |
| Long-term facts | `memory/facts.json` | `remember/recall/search/forget`; newest 24 ride in every prompt as a **[Memory brief]** |
| Notes | `memory/notes/` | titled notes, searchable |
| Shared digest | `shared_brain/` | mirrored + pushed to phone (`/sdcard/Nova/brain/memory.json`) |

Boot prints a recap: *last session, what you last asked, what she answered, remembered facts.*

**Recording everywhere:** the core loop auto-starts a session (`ensureSession`) and records
user+assistant turns — terminal, one-shot CLI, web UI, and MCP/phone tasks all persist.

**Vault (codes/secrets):** `vault set/get/list/delete <name>` — AES-256-GCM at rest in
`memory/vault.json`, key in `~/.nova-cli/.vault-key` (600). She stores by name and confirms
by name only; values are only returned on explicit recall. The vault file alone reveals
nothing if copied without the key file.

## Context system

- **Hard ceiling:** 980,000 tokens (`NOVA_CONTEXT_TOKENS` to tune)
- **Soft window:** ~100,000 tokens (`NOVA_CONTEXT_SOFT_TOKENS`, default `100000`)
- Over the soft window, oldest turns are **compressed by the model** into one
  `[Compressed earlier context]` block (incremental, session-cached, ≤16k chars);
  newest turns always ride verbatim. Under 2,000 dropped tokens it just trims.
- Stored turns cap: **100,000**; conversation send window: last 100,000 turns (then compressed)
- Tool-result allowance: 32k chars (OpenRouter) / 12k (local)
- LLM fetches time out (120s OpenRouter / 600s local) — nothing hangs forever

## Self-modification & self-heal

Standing owner order: she may change **any of her own source/settings** in
`nova-terminal/` when asked — inspect → smallest edit → `node --check` + `smoke-test.mjs`
→ commit → say what to restart. Signing material stays protected; everything else is hers.

`NovaSelfHeal` (`nova-self-heal.mjs`) — syntax-checks all modules, snapshots healthy
files, repairs/rolls back on demand. **Automatic** in three places: terminal boot,
MCP/UI server boot + every 5 min (MCP), and the autostart watchdog's pre-start repair
(broken file → rollback to last healthy snapshot before serving). Snapshots + journal
live in `~/.nova-cli/self-heal/`.

## Phone integration

### MCP tool server (Nova phone brain → PC tools)

- Server name **“Nova-Powers PC”**, local `http://127.0.0.1:17658/mcp`
- Tailscale: `https://airons-macbook-pro.tail90a916.ts.net/mcp` (Serve, tailnet-only; MagicDNS @100.100.100.100 → 100.109.8.46. Do NOT use public DNS — public resolves to DERP relay IPs (199.38.181.x / 209.177.145.x / 2607:f740:f::/…), not the tailnet, and cannot reach tailnet-only Serve)
- Tokens in `~/.nova-cli/`: full (`nova-powers-mcp-token.txt`) and **read-only scoped**
  (`nova-powers-mcp-readonly-token.txt`, Desktop copies of both) — read-only token can
  read/discover only; actions are refused with a scoped message
- **Separation by design:** Nova phone stays the assistant/active model; Nova-Powers is a
  tools-only backend. The `model` arg selects the *PC-side* model per call; it never
  switches the phone's model. Instructions are announced in the MCP `initialize` handshake.
- **Approval:** consequential tools require `approved:true` (after the user approves in
  Nova). Read-only/discovery tools pass freely. The phone build also gates via its own
  `pcjobs` approval (see phone repo).
- **Streaming:** `nova_powers_task` supports SSE when the client sends
  `Accept: text/event-stream` — keepalive comments every 4s defeat the phone's 30s read
  timeout; the final `data:` event carries the result (the phone parser reads the last one).
- Tools-only server: `resources/list` returns `[]`, `ping` supported.

### Nova stream link (PC → phone presence/tasks), port 17655

- Server: `NovaCLI/nova-stream-server.mjs` (needs `NOVA_STREAM_SECRET_HASH` from
  `~/.nova-cli/pairing.json` + `NOVA_STREAM_PORT`)
- Pairing: NOVA1 code (`~/.nova-cli/pair-code.txt`, Desktop copy) carries
  `{v,h,p,s}`; phone proves itself with `x-nova-secret-hash = sha256(secret)` at WebSocket
  upgrade, plus a tailnet-identity (whois) gate for non-loopback clients
- Phone checks `GET /health` then holds the socket; connected = presence

### OpenCode pairing (Nova phone → OpenCode server on this PC)

```powershell
opencode pair --url https://desktop-tsl2l30.tail90a916.ts.net:28443
```

- Prints a one-time link (single use, **5-minute** life). Phone: Connection → OpenCode link →
  paste → **Pair with this link** → flip **group seat** + **steering** switches → **Check now**
- Why HTTPS: the phone app (targetSdk 28, no cleartext config) blocks plain-HTTP origins;
  Tailscale Serve `https://…ts.net:28443` → `http://127.0.0.1:28894` (OpenCode server) fixes it
- Loopback links are refused by the phone by design

### Tailscale Serve mounts (tailnet-only)

| Public (tailnet) | Proxies to |
|---|---|
| `https://airons-macbook-pro.tail90a916.ts.net/mcp` | `http://127.0.0.1:17658/mcp` (MCP) |
| `https://airons-macbook-pro.tail90a916.ts.net:8443/` | `http://127.0.0.1:17660` (Powers terminal UI — owner-locked; verified live 2026-12-15) |
| `https://airons-macbook-pro.tail90a916.ts.net:10000/` | `http://127.0.0.1:17661` (Funnel, public) |

## Autostart, watchdog, logs, firewall

- Autostart: `%USERPROFILE%\.nova-cli\startup\start-nova-powers.ps1` (+ Startup-folder
  `NovaPowersServers.cmd` launcher, `-Watch` loop every 60s: pre-start heal → start
  stream/MCP only if their ports are free)
- Logs: `~/.nova-cli/logs/` (`nova-stream.*`, `nova-powers-mcp.*`, `ollama-warm.log`)
- Firewall rules added: `Nova stream 17655` (TCP 17655 from phone tailnet IP),
  `Nova OpenCode 28894`, `Nova OpenCode HTTPS 28443`
- Restart matrix: edit `nova-powers.mjs` → restart terminal window (+ MCP for phone);
  edit `nova-powers-mcp.mjs` → restart MCP (kill pid on :17658, run autostart script);
  edit `nova-self-heal.mjs` tools → same. The watchdog only relaunches *servers*.

## How this was built (implementation notes)

- **Picker:** runs as an isolated child process in its own console window — the parent
  terminal's readline/echo fights (double-echo) made in-process raw-stdin pickers
  unreliable; child gets a clean raw-mode console, result via temp file.
- **Launch-don't-hang:** interactive apps launch via `cmd start` with `stdio:'ignore'`
  and resolve on process *spawn* — captured pipes otherwise inherit into the child forever.
- **Truncation salvage:** agent replies over the output cap used to leak raw
  ````action` blocks as answers. Now: bigger round budget (4000), a JSON salvage parser
  (closers/backslash repair), and a one-time retry telling the model to resend shorter
  (write script files instead of giant inline commands).
- **Anti-refusal loop:** never-no prompt rules **plus** a code guard — if a reply refuses
  without executing any tool, it's pushed back once to act or research a workaround.
- **Search:** DuckDuckGo HTML bot-blocks this PC (captcha, 0 results) → multi-backend
  search (Bing → Mojeek → DDG-lite → DDG) with Bing redirect-URL decoding; GitHub leg
  also uses the GitHub API repositories search.
- **Skills format:** flat `~/NovaCLI/skills/<name>.md` (what `load_skill` reads) —
  note the older forge harvester writes `<name>/SKILL.md` folders, which `load_skill`
  does not read; `auto_learn` writes the flat format.
- **Atomic memory writes:** tmp-file + rename for every memory/vault write, so a
  shutdown mid-write can never truncate the store.
- **Context:** trim-to-budget first, then compression replaced dropping — oldest turns
  summarize incrementally (session-cached) so facts survive the window.

## Source map (`nova-terminal/`)

| File | Role |
|---|---|
| `nova-powers.mjs` | CLI/REPL, agent loop, prompt, picker, dispatch, conversation mode |
| `nova-tools.mjs` | Local tools (files, commands, search, find/launch apps, git) |
| `nova-mind.mjs` | SisterMind: sessions, facts, notes, vault, shared brain |
| `nova-self-heal.mjs` | Source inspect/repair/rollback/rebuild + snapshots |
| `nova-powers-mcp.mjs` | MCP tool server (SSE, scoped tokens, approval gate) |
| `nova-powers-ui/fancy-server.mjs` + `nova-powers-ui/` assets | Web UI server + page (click picker, folded steps/diffs) |
| `nova-phone-bridge.mjs` | Stream/outbox bridge to Nova phone |
| `nova-github.mjs` | GitHub actions (status/commit/branch + visibility/repo-info API) |
| `smoke-test.mjs` | `node smoke-test.mjs` — syntax + chain + find_app + MCP health |

Related PC files (outside this repo): `~/NovaCLI/nova-stream-server.mjs` (stream link),
`~/NovaCLI/skills/` (skill files), `~/.nova-cli/` (config, memory, vault, logs, tokens).

## Troubleshooting

- **Double-typed characters in terminal:** your terminal echoes + the app echoes.
  Launch with `$env:NOVA_POWERS_TERMINAL_ECHO='off'` for single echo.
- **Picker arrows dead:** restart the terminal window (old code), or use the web UI picker.
- **Phone can't reach MCP:** check `tailscale serve status`, MCP health
  (`http://127.0.0.1:17658/health`), phone VPN up, correct token (full vs read-only).
- **Pairing code expired:** codes live 5 minutes — mint fresh and paste immediately.
- **Slow replies:** long sessions compress over 100k tokens automatically; check
  `/status` for the chain, consider `/level low` (default) and OpenRouter over local
  cold-loads (local first load can take minutes on small RAM).
- **Something broke after an edit:** `self_heal inspect` → `rollback`, or just restart —
  boot/watchdog heal checks roll broken files back automatically.


## "Sister" addressing + Nova phone's automatic use of Powers

- The owner always talks to **Nova phone** first. Nova stays the assistant and active model.
- A chat line starting with the word **Sister** (phone app side) is addressed straight to
  Nova-Powers on the PC: the app strips the prefix and runs it as `nova_powers_task`
  (chat vs workshop by verb) with `approved:true` (the owner's own line is the
  instruction), then lands the answer as a Sister-attributed message. Bare `Sister`
  just names the door.
- Otherwise, phone Nova uses Powers **automatically, with no tool commands named by
  anyone**: when she needs something beyond the phone (PC files/apps/repos, installs,
  builds, research-to-skill, fixes to her own source), she calls the right MCP tool on
  her own initiative. This is taught in the `call_mcp_tool` description she reasons with.
- Full access by design: the phone uses the **full token** (not the read-only scoped
  token) and can reach all 61 tools plus her source through Powers. Consequential
  actions still pass the approval gate (`pcjobs` on the phone, `approved:true` server-side).
- **Phone-source self-fix workflow (Powers side):** `gather_phone_source` syncs the
  persistent clone at `~/NovaCLI/repos/nova` and returns the framework map (build road,
  manifest SDK, recent commits, key modules). Powers then greps/reads the exact files,
  edits smallest, verifies (syntax/fixtures/`phone_workshop` build), commits exact
  files, and pushes non-force. Signing stays PC-only; secrets never leave this PC.


## Automatic reconnect (internet drop → back)

- **Phone (`NovaMcp.rpc`):** every MCP call runs through `withReconnect` — bounded
  retries (2s/4s/8s/16s) on transport/protocol failure, re-doing the whole
  handshake+call. When the road returns (internet back, VPN re-key, PC wake),
  the next attempt succeeds on its own — no re-pairing, no restarts.
- **PC (MCP server):** long calls stream SSE keepalives (`: keepalive` every 4s)
  on the task path, direct-tool dispatch, and models list when the client sends
  `Accept: text/event-stream` — the road stays visibly alive through slow work.
- **PC (watchdog):** `start-nova-powers.ps1 -Watch` re-checks every 60s and
  restarts stream/MCP if they died (with pre-start self-heal rollback).

## Compile anything (`compile_all`)

One call detects the project type in a directory and builds with the right
toolchain in order, verifying an artifact exists before reporting success:
Android APK (`phone_workshop`/gradle) → Cargo → Go → CMake/Ninja →
MinGW gcc/g++ → MSVC `cl` (via `vcvars64.bat`) → javac/Maven → .NET →
Python (PyInstaller, else `compileall`) → npm. Missing toolchains are
**auto-bootstrapped once via winget** (GoLang.Go, Rustlang.Rustup,
BrechtSanders.WinLibs.POSIX.UCRT, Microsoft.VisualStudio.2022.BuildTools,
Microsoft.DotNet.SDK.8, Apache.Maven, Gradle.Gradle), PATH is refreshed from
the registry, and the build retries. Force one builder with `toolchain=<name>`.

Tool count is now **63** (incl. `nova_powers_compile_all`).

## Codex bundle retired (verification migrated to Powers)

The old guard respawned a Python core (`:8765`) and its `llama-server` (`:8081`)
from `Documents\Codex\…
ova-runtime-bundle`, colliding with Powers' own models.
Now: the guard watches Powers' own health (`:17658`), `PYTHON` no longer points
at the bundle, and the local keepalive runs Powers' own model on `:17656`
(`NovaCLI\local-runtime` + 2B GGUF). Each side keeps its own models on its own
ports — Codex `:8765`/`:8081` (if Codex runs them), Powers `:11434`/`:17656` —
with no shared port and no respawn of the other side's servers.

