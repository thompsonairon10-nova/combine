# Combine wiring of record — step progress

Harlem: do each step one by one, tell me when each one done.
Each step recorded here immediately on completion with verdict + evidence.

## Step 1 — Phone opens Combine WebView shell loads PC Powers web address
- Verdict: DONE (one named gap: public funnel address not known/named yet)
- Evidence: NovaPowersPaneActivity loads saved LAN host `http://<host>:17660/` (SharedPreferences `nova_powers/pc_host`, intent extra wins, pairing saves via NovaPhoneTerm.savePcHost), else PUBLIC_FUNNEL_URL default, else bundled exact-layout asset. Page derives pcHost from PC origin when served. JS syntax OK, Kotlin compiles clean (deprecation warnings only).
- Gap: PUBLIC_FUNNEL_URL is empty until Harlem names the funnel address — no address invented.
- Timestamp: 2026-12-10 21:02 EST

- Step 1 re-verified 2026-12-10 21:03 EST on Harlem's "Step one don't change it": shell load order stands exactly (saved LAN :17660 → public funnel default → bundled exact layout), both source seats identical MD5 26ca1a36113739107d3b1d26cd6115ee. Not changed.

## Step 2 — PC Powers web server :17660 serves nova-powers.html exact layout
- Verdict: DONE
- Evidence: apps/powers-pc/server/nova-powers-server.mjs serves the single-source phone asset nova-powers.html at / and /nova-powers.html; live curl MD5 a715eadf96aa2b8ad6149ae91100f644 == file MD5, cmp exact match; /api/health ok.
- Timestamp: 2026-12-10 21:05 EST

## Step 3 — Chat session POST /api/chat real Powers brain/tools
- Verdict: DONE (live brain reply needs PC OpenRouter key — named, not faked)
- Evidence: POST /api/session + /resume + /api/chat in server; realChat calls OpenRouter with config.json ModelOR, tool loop list_dir/read_file/run_command (private/paired only), step events emitted. Live test: session created; no-key chat = HTTP 503 honest offline notice (queued by page), zero fake preview replies; public/preview = clearly labeled "[Preview only — public funnel]" with no brain/tools.
- Timestamp: 2026-12-10 21:08 EST

## Step 4 — Right panel same stream progress/tool events live sync phone/PC
- Verdict: DONE
- Evidence: GET /api/events SSE (event: task) fed by emitStep from chat/tool deeds; page EventSource already consumes it into right panel. Live test: two simultaneous subscribers (phone + PC seats) received byte-identical task event stream (cmp SAME_STREAM_BOTH).
- Timestamp: 2026-12-10 21:10 EST

## Step 5 — Settings real values
- Verdict: DONE
- Evidence: GET /api/models reads config.json ModelOR+Models; POST /api/model writes ModelOR (live test model-a→model-b persisted in config.json, picker+Settings one value, public preview 403); GET /api/settings progress 06:30-21:30, voice phone-side until brain sync, keys "Harlem signs" status only; GET /api/mcp reads real mcp.json; automation absent = honest 404. Page gained Progress/Voice rows wired to /api/settings.
- Timestamp: 2026-12-10 21:13 EST

## Step 6 — Terminal sheet term-sync :17656 token, same PC session both ways
- Verdict: DONE
- Evidence: server starts nova-term-sync.mjs :17656 with shared PC session (runTermLine, ring buffer, cd persists); live test echo+pwd returned real output lines via /term/state; /api/term-token serves token LAN/private only, public-funnel header = 403 preview-only token disabled; bad token = 403.
- Timestamp: 2026-12-10 21:16 EST

## Step 7 — Terminal door default PC Powers; PC down fallback on-device Linux; chat works either way
- Verdict: DONE
- Evidence: termSendReal paired = PC term-sync first; not paired = her Linux (NovaPhoneTerm bridge); PC unreachable while paired = termFallbackLinux labeled "[PC down] Falling back to her Linux terminal on this phone" + repairing step, runs real phoneTermSend; web seat without bridge queues honestly. Chat road separate: PC down = honest offline/queued notice, chat face still works; NovaPhone chat underneath unchanged. JS syntax verified all seats patched.
- Timestamp: 2026-12-10 21:18 EST

## Step 8 — Pairing NOVA1 + term token, brain sync ~/.nova-cli <-> /sdcard/Nova/brain
- Verdict: DONE
- Evidence: server ensurePairing writes ~/.nova-cli/pairing.json NOVA1- code (+Desktop file when present); POST /api/pair LAN-only, wrong code 403, right code returns term token (48 chars live test); GET/PUT /api/brain/shared-memory.json|memory.json pair/token-authed, no-auth 403, put/get round-trip verified. Phone leg: bridge brainRead/brainWrite /sdcard/Nova/brain (Kotlin compiles clean), page pairPc asks NOVA1 code, brainSync both files with steps. One session, one brain mirroring.
- Timestamp: 2026-12-10 21:21 EST

