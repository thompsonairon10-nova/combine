# Wiring 1-8 — Harlem's record, how each was done
Authority: combine README + `docs/WIRING-FOR-MUSE.md` exact spec; PC side done, don't redo.
1. Phone WebView shell loads PC Powers web address (saved LAN, else public funnel, else bundled
   exact layout). Step one unchanged. Gap named: funnel URL unnamed/empty.
2. PC server :17660 serves exact `nova-powers.html` (banner/chat/panels/terminal sheet).
3. Chat: session created/reused, `POST /api/chat`, real brain/tools, reply streams to chat;
   phone chat = NovaPhone same brain/store. Honest offline/queued, no fake replies.
4. Right panel follows live: SSE `/api/events` progress+tool events, steps/THINKING/diff sync
   phone and PC. Phone steps rebroadcast via token-gated `POST /api/phone-steps`.
5. Settings read real values: model config synced picker+NovaPhone, progress window 06:30-21:30,
   MCP real connection file, keys Harlem status-only (material never travels), voice phone-side
   published to `/sdcard/Nova/brain/shared-memory.json` key `voiceState`.
6. Terminal sheet → term-sync :17656 with term token, same PC session both ways.
7. Chat shell door: runs in Nova's on-device phone Linux (approval gate → Linux state → reach preflight → submitTermCommand). The paired PC Powers terminal remains a separate user-facing terminal pane and is not used by the model shell tool.
8. Pairing `NOVA1-…` + term token on PC; brain sync PC `~/.nova-cli` ⇄ phone `/sdcard/Nova/brain`;
   one session, one brain, every screen mirroring. Ports: 17655 stream, 17656 term, 17660 web, 17661 desktop.
