---
name: full-session-handoff
description: "Use when resuming, handing off, or being asked about the 2026-12-12 OpenCode Mac session: deletions, ElevenLabs onboarding in all repos, Nova/Powers daemon wiring, live voice agents, Obsidian indexing, terminal theme, git push via SSH, ADB pairing, Google Workspace OAuth path, and secrets hygiene. Load before asking the owner to repeat setup already done."
---

# Full Session Handoff (2026-12-12)

Owner directive: use your skills and tools first. Search/load relevant absorbed skills
(`~/skills/<name>.md`) and project learnings before asking the owner repetitive setup
questions. Verify live state before claiming status. Never report finished until verified.

## First moves (always)

- Check shared-memory (`~/.nova-cli/memory/shared-memory.json`), SESSION-HISTORY Addendum 3,
  and the Obsidian notes (`~/NovaVault/2026-12-12 Session - Cleanup, ElevenLabs, Nova, Obsidian.md`,
  `2026-12-12 Full Session - What Was Done and How.md`) before asking the owner anything already done.
- Verify, don't assume: service health curls (17658/17660/17655), `git status`, `ssh -T git@github.com`,
  `adb devices`, `mdns services`.
- **Never ask the owner for passwords, tokens, API keys, or codes in chat.** Secrets live only in
  official dialogs, a local Terminal, or local 600 env/config files. Anything pasted in chat is
  treated as exposed: do not use/store/commit it; advise revoke/rotate. Public identifiers
  (key last-4s as printed by CLIs, agent IDs, SSH fingerprint, commit hashes) are safe to record.

## GitHub push (how to get in)

- SSH keypair already exists on this Mac: private `~/.ssh/id_ed25519` (never share/print),
  fingerprint `SHA256:M5m3K8VAbeCa/peRlrAfehCv4H5XRwsHXSGhAXa2QMg`.
- Public key (safe to show owner): `ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIEHTnxZOyZoMHh5+fucnFeaeFSTnZu68qAfWOfII7E5E airon-macbookpro-nova`
- Owner must register that PUBLIC key in the browser at https://github.com/settings/ssh/new
  while signed in as `thompsonairon10-nova`. Until then `Permission denied (publickey)` is
  expected — the repos are not broken. Verify the fingerprint shown on GitHub matches exactly.
- After the owner says "added": remotes are already SSH
  (`git@github.com:thompsonairon10-nova/<repo>.git`); run `git push` per repo (nova, combine,
  Nova-Powers-CLI) and verify ahead=0/clean. Local bare backups: `~/git-backup-remotes/<repo>.git`.
- Public fetch/clone needs no auth. `.env`/`~/.nova-cli` secrets are gitignored/local — never commit.
  whisper.cpp ignore is local via `.git/info/exclude` (upstream ggml-org — do not push there).

## ElevenLabs (all repos already onboarded)

- Per-repo keys exist only in each repo `.env` (600, gitignored): Nova-Powers-CLI …6661,
  hermes-agent …f9c1, nova …c264, combine …72c2, modelcontextprotocol-servers …50e8,
  whisper.cpp …48c8. Never print values. Nova vault `elevenlabs` entry = the 6661 key
  (AES-256-GCM via `nova-mind.mjs` vault functions, key file `~/.nova-cli/.vault-key`).
- Onboard a new repo the same way: `npx -y @elevenlabs/cli@latest onboard init` then
  `onboard check --written --env-path .env` (owner approves in browser; clipboard cleared).
- A 64-hex string is an API Key **ID**, not a secret key (real keys use the `sk_` format).
- Shared voices: search `GET /v1/shared-voices?search=...`; add with
  `POST /v1/voices/add/{public_owner_id}/{voice_id}` body `{new_name, bookmarked:true}`.
  CLI-minted API keys lack `voices_write` — use the CLI OAuth credential instead: run the CLI
  in a temp folder with `ELEVENLABS_API_KEY` unset so it falls back to the Keychain OAuth login.
- Agents: create with `POST /v1/convai/agents/create` (not `/agents`). English agents must use
  `eleven_flash_v2` or `eleven_turbo_v2` (not `eleven_flash_v2_5`). Signed URLs:
  `GET /v1/convai/conversation/get-signed-url?agent_id=...` (singular "conversation").
- Agents created: Powers `agent_6801m9n4cqvwf328dpyqq61nwttytyw`, Nova `agent_2201m9n5nev8fvesx64szf0wtty9`,
  voice Veda Sky - Sweet, Real & Interactive (`ufIE5LzEQaxC6o6nZyLw`), LLM `gemini-3.5-flash`.
  Live mode is the hosted LLM only (no local tools/memory) — say so honestly. Talk links:
  https://elevenlabs.io/app/talk-to?agent_id=<id> for either agent.

## Nova / Powers services

- Canonical: root LaunchDaemons `com.nova.powers.mcp` (127.0.0.1:17658) and
  `com.nova.powers.ui` (17660), both started with `--env-file=/Users/aironthompson/Nova-Powers-CLI/.env`;
  stream user agent on 17655. User-domain duplicate agents were removed (backups in
  `~/.nova-cli/launchagents-backup/`). Diagnose duplicates via `launchctl print system/<label>`,
  plist comparison, and EADDRINUSE logs — fix by editing the daemon plists (sudo) and
  `launchctl bootout system/<label>` + `bootstrap system <plist>`, not by killing PIDs repeatedly.
- Voice endpoints in fancy-server: `GET /api/elevenlabs/live-voice/session` (signed URL),
  `POST /api/elevenlabs/tts` (Veda TTS, ≤2000 chars), `/vendor/elevenlabs-client.js`,
  `/live-voice-ui.js`. API key stays server-side in daemon env — never in browser code.
- Mac mic loop (this repo): `bash cli/mac-voice-loop.sh 5` — speak during recording;
  mic (Apple Speech) -> ElevenLabs TTS -> speakers. Helpers auto-build with `swiftc`.
- Bluetooth on this Mac: JLab GO Sport+ is default input AND output. Browser mic needs a
  secure context: localhost or Tailscale HTTPS (`https://airons-macbook-pro.tail90a916.ts.net:8443/` → UI;
  root HTTPS → MCP). BT mic use switches to headset profile (normal).

## Terminal and web UI

- Terminal: owner's own line is the teal `You ›` prompt, restored after every reply; Sister
  answers carry the `⬢ Nova` header. Colors now follow GitHub `anomalyco/opencode` dark theme
  constants in `nova-powers.mjs` (primary #fab283, secondary #5c9cf5, accent #9d7cd8,
  diff-added #4fd6be, text #eeeeee, muted #808080). Keep layout; recolor via constants only.
- Web UI: OpenCode-style sidebar/theme override in `index.html` + `live-voice-ui.js`;
  all original IDs/endpoints preserved. When restyling, prefer appended overrides over rewriting
  working JS, and verify with curl counts + endpoint checks after restart.
- Windows-ism bug fixed: `2>nul` -> `2>/dev/null` across `nova-*.mjs` (created junk `nul` files on Mac).

## Deletions and admin patterns

- Deletion workflow that worked: inventory (find/du/Spotlight) → ask scope → quit app first →
  delete → re-scan verify → check secondary locations (Untitled backup volume, `~/.cache`, keychain).
- Already removed (do not resurrect): ChatGPT + all Codex/OpenAI data, Chrome + profile/updater/
  keychain item, OpenCode Desktop app+data+DMGs (CLI kept: `~/.opencode`, shared config/data).
  OpenCode Desktop removal used a detached script because the session lived inside the app being removed.
- Sudo is passwordless at owner request (`/etc/sudoers.d/90-aironthompson-nopasswd`; revoke with
  `sudo rm` of that file). Root file ops earlier used the macOS admin dialog — password only in dialog.

## Obsidian indexing

- Vault `~/NovaVault` (local-only, not a git repo): links never copies — `brain/` -> `~/.nova-cli`,
  `skills/` -> `~/skills`, `repos/` symlinks to all six repos.
- Regenerate the index anytime: `python3 ~/NovaVault/scripts/build_sessions_index.py`.
  Secrets/message bodies are excluded by design; verify with a secret-pattern grep after generating.

## Phone ADB (Wi-Fi debugging, not yet paired)

- ADB: `~/platform-tools/adb` (1.0.41); `ADB_PATH` wired into Nova daemons/stream + `~/.zshrc`.
- Pairing: owner opens phone Wireless debugging → *Pair device with pairing code*, keeps dialog open,
  then in Mac Terminal: `~/platform-tools/adb pair <IP:pairport> <code>` + `adb connect <IP:connectport>`;
  verify `adb devices -l` shows `device`, then `getprop ro.product.model`. Codes are typed in Terminal
  only — never ask for them in chat. mDNS (`adb mdns services`) discovers connect/pairing services on LAN.

## Google Workspace (not connected — gate!)

- Official remote MCP servers exist per product (`https://gmailmcp.googleapis.com/mcp/v1`, Drive,
  Docs, Sheets, Slides, Calendar, Chat, Tasks, People). Setup needs a Google Cloud project,
  MCP services + APIs enabled, an OAuth client with **"Use this client for an AI-powered agent"**
  (Personal mode quick setup does this in one browser flow), scopes (recommend read-only first),
  Client ID/Secret stored only in a local 600 file, then browser sign-in per server.
- **Gate vc94 (owner Order 12) removed all connectors except the mail connector (itself later removed entire, owner order)** and deleted NovaBridge's
  Gmail/Google OAuth stack. Do not reconnect Google to Nova without an explicit new owner scope decision.

## Tahoe / Xcode (decided — do not redo without asking)

- Do NOT install Tahoe on this 2014 MacBookPro11,3: OCLP 2.5.1 stable stops at Sequoia; Tahoe needs
  OCLP 3.0 RC with reported GPU-acceleration breakage on this model. Safari 27.2 is installed.
- Full Xcode skipped by owner choice (no Apple ID; Apple CDN verified to redirect unauthenticated
  downloads to `/unauthorized/`). CLT is present and sufficient (git/clang/swiftc). `xcodes` 2.2.1 CLI
  is at `/usr/local/bin/xcodes`; later path is `xcodes install 16.4` after the owner creates an Apple ID
  and enters credentials only in that Terminal window. Never install Xcode from unofficial mirrors.

## Pending owner steps (check these before re-asking)

1. Register the SSH public key (above) on GitHub as `thompsonairon10-nova`, verify fingerprint, say "added" → push via SSH.
2. Phone pairing dialog open → pair/Connect in Terminal (above).
3. Google OAuth client created + stored locally + scope decision (read-only recommended).
4. Rotate any password/token pasted in chats (values intentionally never recorded here).
