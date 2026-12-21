# JARVIS — God's Eye View integration

JARVIS is Nova's live-intelligence interface. Its visualization engine is the
actual MIT-licensed upstream **God's Eye View** project:

- Upstream: https://github.com/bilawalsidhu/gods-eye-view
- Pinned commit: `ffd7681239ae39d5937a8f438c713c06a8f23fac`
- Code license: MIT (the checkout carries `LICENSE`). Third-party data and
  visual assets keep their own licenses — see `DATA_SOURCES.md` and
  `THIRD_PARTY_NOTICES.md` inside the installed checkout or upstream.
- Installed location: `~/.nova-cli/engines/gods-eye-view` (managed clone + `npm ci`
  via `nova-jarvis-engine.mjs`, override with `NOVA_JARVIS_ENGINE_DIR`).
- No upstream source is copied into this repository; the engine is installed and
  managed at runtime, with attribution kept in the checkout and on the phone HUD.

## Architecture

One shared service inside the existing Nova-Powers worker:

- `nova-jarvis.mjs` — tool entry point (`jarvis`) used by the CLI and the
  `nova_powers_jarvis` MCP tool. Feeds: USGS quakes, NOAA storms, adsb.lol
  flights, Open-Meteo weather, BBC World news, CelesTrak satellites, aggregated
  briefings. TTL disk cache, bounded 2-attempt retry, stale fallback flagged
  honestly, source attribution + fetchedAt on every result.
- `nova-jarvis-commands.mjs` — pure natural-language command router turning a
  spoken/typed command plus map context into an upstream God's Eye View "view"
  (camera, layers, style, map, follow/cockpit, annotations) and plain reply.
  Supports places, coordinates, zoom, layers (flights, satellites, military,
  earthquakes, weather, storms, news, fires, imagery, wind, cameras, ships, air
  quality, launches), visual styles (normal, night vision/NVG, thermal/FLIR,
  noir, retro — simulated filters are labelled), satellite imagery, follow and
  simulated cockpit, resets and live briefs.
- `nova-jarvis-engine.mjs` — managed engine lifecycle: `installEngine` clones the
  pinned upstream commit and installs dependencies; `startEngine` spawns Vite at
  `127.0.0.1:17666` with base `/jarvis/` and waits for health; `stopEngine`
  terminates it; `healthEngine` probes the running page; `recoverEngine` clears a
  stale process and restarts with bounded retries; a 20s watchdog recovers a
  crashed owned engine (bounded 3 restarts in 5 minutes, then named failure).
  Also implements the shared command spool (`~/.nova-cli/jarvis/commands.jsonl`),
  MCP discovery (`mcp_discover`) of the engine's own 33-tool MCP server plus any
  configured external JARVIS MCP servers (`~/.nova-cli/jarvis-mcp-servers.json`
  or `NOVA_JARVIS_MCP_SERVERS`), and `mcp_call`.
- `nova-powers-mcp.mjs` — exposes `nova_powers_jarvis`; SSE streaming progress
  when the caller sends `Accept: text/event-stream`; approval gating for
  mutating/process actions (read-only feeds, commands, status, discovery are
  read-only).
- `cli/nova-stream-server.mjs` — existing authenticated connection routes (no
  new pairing): `POST /jarvis/session` exchanges the existing Nova-Powers MCP
  bearer for a short-lived HMAC JARVIS session; `GET /jarvis/?s=...` sets an
  HttpOnly cookie and proxies the upstream engine (assets + `/api/*`) to
  `127.0.0.1:17666`; `POST /jarvis/command`, `GET /jarvis/commands?after=`,
  `POST /jarvis/tool`, `GET|POST /jarvis/engine` require that session and call
  the existing MCP tool. Engine offline returns honest 503 JSON.

The phone's `NovaJarvisActivity` loads `…/jarvis/?s=<session>&embed=1` in a
WebView, controls the globe through the upstream embed `gev:view` message, and
adds a native HUD. `NovaJarvis` reuses `NovaMcp.BAKED_SISTER_URL` /
`BAKED_SISTER_TOKEN`; no credential is shown or logged. Nova's `jarvis` tool and
chat door ("open JARVIS", "god's eye"…) invoke the same capabilities.

## JARVIS voice (ElevenLabs)

JARVIS uses its own settings key `jarvisVoiceId` (default follows Nova's current
voice). Nova's own voice key (`speakVoiceId`) is never changed by JARVIS
settings. Selection, custom Voice ID and sample preview live under Settings →
JARVIS (`NovaJarvisSettings`, also the JARVIS gear dialog). Speech reuses the
existing secure ElevenLabs road (`NovaVoiceStack.speakInVoice` /
`NovaElevenLabs`), streams chunk by chunk, and is interrupted via
`NovaVoiceStack.stopPlayback()`. No credentials are exposed and no credits are
purchased.

## Verification

- `node --test tests/jarvis.test.mjs tests/jarvis-engine.test.mjs`
- `npm test` / `npm run check`
- Source-level Kotlin/Java compile harness for NovaPhone and Combine
- Live verification: engine install/start/health/stop, upstream `/api/flights`
  through the authenticated proxy, natural-language command → view (Tokyo/NVG/
  satellite imagery), 33-tool MCP discovery/call, SSE brief stream.
