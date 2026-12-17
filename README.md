# combine — Nova Phone ⇄ Nova-Powers, one project

The phone source is at vc315 / 15.5.223. The Powers CLI source snapshot
is under `apps/powers-pc/cli/`, alongside the existing PC server and
terminal-sync components. Both sides include the adaptive runtime memory
skill. See [the runtime record](docs/readmes/ADAPTIVE-RUNTIME.md).

[Adaptive runtime engineering record](docs/readmes/ADAPTIVE-RUNTIME.md)

One repo, two deployables, one shared link. This repo was empty
on GitHub and is used for this combined project.

## Terminal history fix

The phone source is synchronized with the local Nova v15.5.222 (vc314)
project. The terminal-history fix preserves each tab's visible history
and cursor and rejects stale poll responses. Run
`python3 apps/phone-android/tests/test_phone_terminal_history_contract.py`
for the source checks. See [the terminal README](apps/phone-android/TERMINAL-PANE.md)
and [build verification notes](docs/readmes/BUILD-SIGN-VERIFY.md).

## Layout

```
apps/
  phone-android/   Nova phone app (com.nova.agent). Chat side
                   STAYS THE SAME — regular chat, no Linux
                   userland added, no chat changes.
  powers-pc/       Nova-Powers on the PC: terminal REPL (the
                   real session), web UI, MCP, ADB hands,
                   stream server producer.
packages/
  protocol/        The link contract both sides build against:
                   envelope frames, ports, pairing, term sync.
  brain/           Shared-memory format (PC ~/.nova-cli ⇄
                   phone /sdcard/Nova/brain).
```

## The combined app (what's being built)

One app on the phone: regular Nova chat (unchanged) **plus a
Powers terminal pane in the app**. The pane is a thin client —
the real Powers session runs on the PC and is the single source
of truth. Typing in the phone pane executes in the PC session;
everything the terminal prints streams back to the pane, and
the PC terminal window shows the same session live. One
session, synced both ways. See `packages/protocol/`.

Offline: typed lines queue in the existing envelope outbox
and deliver on reconnect (same mechanism jobs use today).

## Ports

| Port | What |
|---|---|
| 17655 | Nova stream server (envelope jobs PC → phone) |
| 17656 | Powers terminal sync (phone pane ⇄ PC session) |
| 17660 | Powers web UI (local) |
| 17661 | Powers desktop UI (local) |

Pairing: `NOVA1-…` code (Desktop\NOVA-PAIR-CODE.txt /
~/.nova-cli/pairing.json). Term-sync token:
~/.nova-cli/term-token.txt — never commit tokens or keystores.

## Build order

1. PC: terminal-sync endpoint wired into Powers
   (`apps/powers-pc/terminal-sync/`).
2. Phone: terminal pane in the chat screen; chat unchanged.
3. APK: build from the phone's stamped source bundle
   (vc249-source, per-file SHA-256 in its INDEX.md; source pin
   stamped by the build), sign with the 2026 keys, install and
   verify over ADB.

## Settings

The web UI's Settings face is wired the same as NovaPhone's —
same rows, same sources, no fake switches, Harlem-held keys.
See `apps/powers-pc/web-ui/SETTINGS.md`.

## Status

Scaffolded 2026-12-10, pushed and iterated on GitHub (builds 171+).
Phone chat side untouched by design.

**God mode is always on here, both sides, no toggle:** phone-side
`NovaGate` bypasses ASK-mode approvals in the real runtime path
(purchases always-ask, Never-mode caps, and explicit per-instance
consent asks still stand); the PC server executes the owner's session
directly with no approval gate of its own. Remote reach is automatic on
the PC side (remote_discover/remote_connect in canonical Powers):
Tailscale peers, ADB devices, local services and configured MCP endpoints
are discovered and probed before claiming anything unreachable. Persistent execution: conversation is not the lifetime of a project —
project state (task / workstate / acceptance / evidence / learned
solutions / checkpoints) persists in `.nova` workspaces, completion is
reported by verified state (IN_PROGRESS → IMPLEMENTED → VERIFYING →
PARTIALLY_VERIFIED → BLOCKED → COMPLETE; COMPLETE only when acceptance
checks passed), and phone (conversation, compact memory, approvals) +
computer (heavy execution, detailed store) resume each other's work
over NovaLink/MCP instead of starting over. Owner law: one source each, always
push — every component keeps exactly one canonical copy in its repo,
duplicates are removed, and verified changes are committed and pushed
before being called done. Obsidian: each machine keeps one shared Nova
vault (links named like the repos — `nova`, `Nova-Powers-CLI`, `combine` —
plus the brain store by symlink/junction; canonical setup script in
`Nova-Powers-CLI/autostart/macos/setup-obsidian-vault.sh`). Free app, git
is the sync, the vault itself is local-only and never committed.
(Canonical sources remain
the separate `nova` and `Nova-Powers-CLI` repos — this repo is the
combined integration copy; keep its phone/PC copies synced from them.)

## Framework everything UI — READMEs
Per-area step-by-step how everything was built: [docs/readmes/README.md](docs/readmes/README.md)
Previews in `previews/`, phone source in `apps/phone-android/`. The PC
CLI/MCP/UI stack is the canonical `Nova-Powers-CLI` repo (god-mode-aligned);
this repo's PC side is only `apps/powers-pc/` (server + terminal-sync).
Excluded named plain: keys/pass/tokens (pair code redacted), linux-payload.zip, signed APKs.

## Authorized work guidance

The agent guidance prioritizes direct execution of authorized tasks, clear reporting of genuine blockers, and existing security and approval gates. See the Nova phone prompt and the Powers AUTHORITY.md for the full guidance.

## Build delivery records

See [BUILD-DELIVERY-LOG.md](BUILD-DELIVERY-LOG.md) for verified results, failures and recovery steps. Signed builds are delivered to the phone after verification. Installation requires a separate request.

## Powers Terminal step details

See [the step details guide](docs/readmes/POWERS-TERMINAL-STEPS.md) for the source, display behavior, limits and tests.

See the [generic wording audit](docs/readmes/GENERIC-WORDING-AUDIT.md) for findings and review locations.

See the [Graphify source guide](GRAPHIFY-SOURCE-GUIDE.md) for the source graph and refresh instructions.

See [Nova chat message rendering](docs/readmes/NOVA-CHAT-MESSAGE-RENDERING.md) for message links, code visibility, and action-card motion.

See [compiled documents and text fallback](docs/readmes/COMPILED-DOCUMENTS.md) for the index and refresh instructions.

### Powers conversation

The Powers phone conversation shows your messages, agent replies, and short updates about what is happening and why. The banner bubble remains unchanged. Raw tool output stays out of the conversation. See the Powers Terminal step guide for details.

### YouTube Powerful 10

The Powers and Nova skill libraries include the ten discipline practices. See [source notes and video links](docs/readmes/YOUTUBE-POWERFUL-10.md).

### Repository knowledge refresh

After every source update or build, run `bash tools/refresh-repository-knowledge.sh` from the repository root. It regenerates the searchable document index, generated code catalogs, original-text fallback bundle and Graphify document/source references. Edit the original Markdown or text files. Protected documents are excluded from generated text and graph content. Review Graphify's partial-extraction warnings and verify the relevant tests.

### Desktop control and recovery

See [desktop control, recovery and knowledge maintenance](docs/readmes/DESKTOP-RECOVERY-KNOWLEDGE.md) for setup, privacy, limits and verification.

### Latest build verification

See [vc324 verification and recovery notes](docs/readmes/BUILD-VERIFICATION.md) for passed checks, corrected failures and remaining device checks.


[Mobile ADB recovery](docs/readmes/MOBILE-ADB-RECOVERY.md) — verified mobile-data connection and recovery precautions.


## Phone and Mac control

See [Phone and Mac routing](PHONE-MAC-ROUTING.md) for ADB selection, accessibility shutdown and verification.

## Shared Powers Terminal model

The phone terminal's model picker sends the Mac Powers CLI's existing
`/openrouter` or `/local` command to the canonical Powers session, regardless
of which phone tab is selected. The terminal service writes the validated
selection to `terminal-model-selection.json`; the main REPL and spawned Powers
tabs apply it before their next request. It does not change Nova's main chat
model or run slash commands in shell tabs. In-flight replies keep their model.

In Mac Terminal, `/models [filter]` opens the model picker in the current
terminal. Use arrow/PageUp/PageDown and Enter, or click a row twice to select;
Escape cancels. `/commands [search]` lists every catalogued slash command and
tool alias, filtering by command name or description.

Phone-sent messages are shown locally once. Matching `Phone ›` mirror echoes
are suppressed per session for 30 seconds, even if a mirror frame repeats.

## Recovery and temporary previews

Powers can check standalone JavaScript in a temporary workspace using
`sandbox_test`. On macOS, a supplied functional test runs under the OS
sandbox with network access denied and file writes restricted to the temporary
directory. `self_heal preview` checks a proposed module edit without changing
the live file. An approved repair runs the preview first and keeps a rollback
snapshot. A syntax-only pass does not establish functional correctness.

Nova's phone `sandbox_test` stages text in app cache and checks read-back,
optional JSON parsing and required strings. It does not execute code. Use the
authorized Linux or source workshop tools for functional tests. Nova allows
three recovery pivots per turn. Genuine failures are reported in plain language
and detailed evidence remains in the journal. Existing approval gates remain.

## Nova Snaga Python runner

The combined source mirrors Nova's dynamic Python runner under
`apps/nova-snaga/`. Python tools run only under macOS `sandbox-exec` or Linux
`bwrap`, with unsupported or unavailable sandbox runtimes failing closed.
AST and source-pattern checks are diagnostic only. See
`docs/readmes/NOVA-SNAGA-PYTHON-SANDBOX.md` and run
`python3 apps/nova-snaga/tests/test_snaga_runtime_sandbox.py` on macOS to test
the enforced boundary.

## Search in the phone Powers terminal

The Commands picker uses a phone asset generated from Powers' canonical CLI
shortcut and tool catalog. Search matches command names and descriptions.
Choosing a command places it in the terminal input. The Model picker loads the
available OpenRouter model ids from the paired Mac and filters them as you
type, including a single letter. Search results are case-insensitive.

Regenerate the command asset before a phone build with
`node tools/export-terminal-catalog.mjs <nova-phone-assets> <combine-phone-assets>`
from either the Powers CLI or Combine repo.

## Android build toolchain

The phone APK build uses D8/R8 9.1.57 with Kotlin 2.4.21 so Kotlin metadata is
read and preserved by a compatible compiler. The Nova build script verifies
the tool version and pinned SHA-256. Keep the downloaded R8 jar in the local
APK toolchain as `r8-9.1.57.jar`; see Google's [Kotlin/D8/R8 compatibility table](https://developer.android.com/build/kotlin-support?hl=en).

## December 16 source audit

The combined phone manifest now mirrors Nova vc329. The Powers CLI mirror
includes the local PATH repair for Codex and `rg`, the verification-evidence
formatter, and the source files imported by the runtime. The recovery budget
is four failed attempts after an alternative, matching Nova-Powers-CLI.
Existing pairing data was unchanged.

### Chat ADB controls

“Turn ADB on” and “Turn ADB off” address both USB and wireless debugging through the existing chat automation approval gate. Nova requires its existing Android WRITE_SECURE_SETTINGS grant, reads each setting back, and reports partial failures. No permission is granted automatically; Android protected prompts remain intact. Saved pairing records and PC-link configuration are not edited. Settings readback does not prove transport connectivity. Live device toggling remains unverified.
