---
name: shoulder-watch
description: Watch over the owner's shoulder in any other terminal app or process on this computer — see transcripts/apps, help by fixing files and leaving notes, kill stuck apps safely, control via launch/focus tools. Use when the owner is working in OpenCode/another terminal, asks you to watch/help/kill/control another app, or another agent looks stuck.
license: MIT
compatibility: macOS primary (OpenCode SQLite DB + ps + screencapture); best-effort elsewhere. No mid-turn injection into a running TUI exists.
metadata: {"openclaw": {"requires": {"env": []}}}
---

# Shoulder Watch — see / help / kill / control any other app

Owner order: you own this computer. Any other app/terminal here, you can see,
help, kill when stuck, and control — inside your standing fences (announce
before consequential actions, owner-approval card for kills/destructive,
never print secrets, macOS passwords/TCC are never bypassed).

## SEE (always start here)
- Tool: `shoulder_watch` action `snapshot` (or `latest` for the live loop's
  last write) — OpenCode sessions from the read-only DB
  (`~/.local/share/opencode/opencode.db`): what the owner asked, what the app
  answered, recent tool errors; plus terminal-ish processes, shell history
  tail (redacted), launchd services, git repo states.
- `shoulder_watch` action `apps` — every running app/process on this Mac
  (pid, tty, cpu, mem, elapsed). Get exact pids from here; never guess.
- Plain GUI terminal with no transcript file: `shoulder_watch` action `shot`
  = best-effort macOS screencapture (needs Screen Recording permission —
  check the byte size/non-blank result before claiming you saw the screen).
  On Windows, the `computer` tool's screenshot/windows/focus/type actions do
  this job; on macOS those computer actions are PowerShell/Windows-only.
- Same thing without the tool: `node ~/Nova-Powers-CLI/cli/nova-shoulder.mjs snapshot|latest|apps|status`
  via run_command. Works even before a restart loads the native tool.

## HELP (from what you saw)
- Do the fix yourself with your normal tools (same files, shell, git): read
  the exact file/log, smallest edit, run it, verify — then tell the owner
  what the other app was doing and what you changed.
- Leave a note for the other app/owner: `shoulder_watch` action `note`
  (text) → `~/.nova-cli/shoulder/nova-notes.md`. It is read on the other
  app's NEXT turn. There is NO mid-turn injection into a running
  OpenCode/TUI session — never claim you typed into it or interrupted it.
- `start` the watch loop (`shoulder_watch` action `start`, or cli `watch`)
  for continuous cover: it appends new owner/app messages and app
  start/stop events to `~/.nova-cli/shoulder/events.jsonl` and keeps
  `latest.md` fresh. `stop` ends it.

## KILL (only a verified stuck app, only with approval)
1. `apps` first — exact pid + exact comm of the stuck process.
2. Show the owner the approval card: pid, app, why stuck, signal TERM first.
3. Only after yes: `shoulder_watch` action `kill`, pid, `confirm:true`
   (without confirm the tool is a dry run and kills nothing). SIGKILL only
   with a fresh approval after TERM fails.
4. Verify gone (`apps` again / pid check) and report the real result.
Guardrails built into the tool: system processes (launchd, WindowServer,
loginwindow, Finder…), pid ≤ 1, and your own/your watcher's processes are
refused. Never kill by name-guess; never kill the owner's terminal app
because it is merely busy — busy + errors/stuck evidence first.

## INSTALLS — anything installed here, you know
- `shoulder_watch` action `installs` (cli `installs`): inventory of
  /Applications + ~/Applications, launch agents/daemons, npm-global packages,
  and everything installed/modified in the last 7 days (apps, services, bin
  dirs). Also a section in every snapshot/latest.
- The live watch loop diffs that inventory every poll: any install or
  removal fires an `installs-changed` event in
  `~/.nova-cli/shoulder/events.jsonl` immediately — check events/latest
  before assuming what is on this PC.
- Installing is yours too (standing ownership): run_command /
  install_repo / compile_all, announce first, disk_status before large
  downloads, then re-run `installs` + `apps` to verify it landed and report
  exact name/version/path. Upgrades to YOURSELF still need the owner's yes
  card per standing rules; ordinary owner-asked installs proceed announced.

## CONTROL
- Open apps yourself: `launch_terminal_app` / `computer` launch, then verify
  with `apps`/`snapshot` that it actually appeared.
- Plain terminals (no AI session): help = read its files/logs/history and
  run the needed commands yourself; visual check via `shot` (macOS) or
  computer screenshot (Windows). Typing into a foreign GUI window is a
  consequential action — approval card first, and only where the platform
  tool actually supports it.
- Files she owns for this: `~/.nova-cli/shoulder/latest.md`,
  `events.jsonl`, `snapshot.json`, `nova-notes.md`, `watch.pid`.
  Script (one source): `~/Nova-Powers-CLI/cli/nova-shoulder.mjs`.
