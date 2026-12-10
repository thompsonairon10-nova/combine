# Phone side — spec (chat side unchanged)

The Nova phone app (`com.nova.agent`) keeps its regular chat
exactly as-is. The only addition is a **Powers terminal pane**
in the app, synced to the PC Powers session:

- Pane placement: a tab/segment beside chat in the existing
  chat screen (chat first, terminal second). No chat behaviour
  changes; no on-device Linux added.
- Rendering: scrolling output view fed by
  `GET /term/state?since=<n>` (poll ~1s; ANSI already stripped
  PC-side). Input box at the bottom posts
  `POST /term/input {line}` with header `x-nova-term-token`.
- Connection: PC LAN IP + :17656 from `packages/protocol/`;
  pair once with the NOVA1- code flow already used by the
  stream link. PC Powers session is authoritative — the pane
  is a thin client.
- Offline: queue typed lines locally and flush on reconnect
  (same envelope-outbox pattern as jobs today).
- ADB remains the fallback control channel (install, launch,
  screencap, logs) — `nova-phone-debug.mjs` PC-side.

APK notes: build from the stamped source bundle the phone
carries (`vc249-source`, INDEX.md SHA-256 per file; source pin
stamped by the build into NovaSourcePin), sign with the 2026
keys, then install/verify over ADB. Do not build from the
older PC `nova-audit-fix` tree (vc219 base) — it is behind the
phone (vc249 source / vc251 installed).
