# NovaPhone Live Voice — Design

Date: 2026-12-23 · Status: PENDING OWNER APPROVAL · Size: project

## Intent

Bring the CLI live loop (`cli/mac-voice-gemini-live.py`: full-duplex
ElevenLabs Conversational AI over one websocket — continuous mic up,
agent audio down, talk-over-her interruption) to NovaPhone, with a
per-session switch between two brains:

1. **ElevenLabs agent mode** — byte-for-byte the CLI experience on the phone.
2. **Nova mode** — Nova herself answers: full memory, tools, personality.

Owner decision (2026-12-23): both modes, switchable per session.

## What exists today (verified by inspection)

- CLI loop: signed URL minted server-side (key in `~/nova/.env`, never
  on clients), `conversation_initiation_client_data`, `user_audio_chunk`
  (base64 PCM16 @16 kHz), `audio_event` @24 kHz, `ping`/`pong`,
  `user_interrupted` flush. `go_live` in Nova-Powers launches it in a
  Mac Terminal; Gemini bridge / local loop are quota fallbacks there.
- PC already exposes `nova_powers_elevenlabs` MCP tool with
  `signed_url` action (`nova-tools.mjs`) — the phone can mint a
  short-lived URL through the existing paired MCP server. Key stays
  on the Mac. No new PC endpoint, no pairing/NovaLink changes.
- Phone: `NovaElevenLabs.kt` does one-shot TTS (baked key, sentence
  chunking, circuit breaker); Linux voice-stack assets exist
  (`nova_hear.py` local faster-whisper: WAV in → transcript JSON out,
  on-device). No `AudioRecord` streaming exists yet — that is the
  main new phone component.

## Approaches considered

- **A. Phone-native ElevenLabs clone only** — fastest, but the voice
  is a cloud persona without Nova's memory/tools. Rejected as sole
  mode (kept as mode 1).
- **B. Mac relay** (phone audio → NovaLink → Mac loop → back) — reuses
  CLI loop verbatim, but dies when the Mac sleeps and adds latency;
  also needs a new audio channel type on the tunnel. Rejected.
- **C. Two modes on one phone engine (CHOSEN)** — one Kotlin live
  engine (mic capture, playback, energy VAD, barge-in) with two
  backends selected per session. Shares ~80% of code between modes.

## Design

### Phone: `NovaLiveVoice.kt` (new)

- **Capture:** `AudioRecord` 16 kHz mono PCM16, ~64 ms blocks
  (mirrors CLI `BLOCK=1024`), bounded queue (~0.5 s backlog, drop-oldest
  like the CLI `to_ws` queue).
- **Playback:** `AudioTrack` 24 kHz PCM16 with a jitter buffer
  (mirrors CLI `to_spk`); barge-in = flush buffer + cancel in-flight TTS.
- **Energy VAD:** RMS gate (same metric the CLI loops print) to detect
  talk-over during playback in Nova mode; in ElevenLabs mode the
  server emits `user_interrupted`, which flushes playback identically.
- **UI:** Live button in chat (existing voice affordances) opening a
  minimal live card: mode toggle (Nova / ElevenLabs agent), live
  captions (user transcripts + agent text as they arrive), stop button.
  Manual start only — never auto-starts (mirrors `go_live` owner order).

### Mode 1 — ElevenLabs agent (CLI-faithful)

- Mint signed URL via existing MCP `nova_powers_elevenlabs`
  (`action:signed_url`) over the paired Nova-Powers server; connect
  `wss` with `convai` subprotocol; send the same initiation payload;
  stream `user_audio_chunk`; handle `audio`, `ping`→`pong`,
  `user_interrupted`, `user_transcript`, `agent_response` exactly as
  `mac-voice-gemini-live.py` does. If minting fails (PC offline),
  fall back to Nova mode with a clear notice — never a dead button.

### Mode 2 — Nova brain (streaming pipeline, half-duplex turns, live feel)

1. Mic blocks → energy VAD segments utterances (endpointing ~800 ms silence).
2. Segment WAV → existing on-device hearing leg (`nova_hear.py` via
   Linux bridge) → transcript. (Cloud STT is a later swap if latency
   demands; on-device keeps privacy and works offline-ish.)
3. Transcript → Nova's existing chat turn executor (same path as typed
   chat; full memory/tools/personality).
4. Reply text → existing `NovaElevenLabs` sentence-chunked TTS,
   playback starts at first sentence; barge-in (VAD energy during
   playback) stops playback and cancels the TTS stream.
5. Captions show transcript + reply text in the live card; the turn
   also lands in the chat thread like a normal Nova message.

### PC side

- No new endpoints. Reuse `nova_powers_elevenlabs` signed_url.
- `go_live` unchanged (Mac loop). Phone mode choice is phone-local;
  PC status tools may later report phone-live state (out of scope v1).

### Constraints preserved

- Pairing, NovaLink tunnel, MCP connection/token, ADB, Build 332
  reconnection: untouched. Signed-URL mint reuses the existing MCP
  server entry the phone already pairs with.
- API key never leaves the Mac (ElevenLabs mode) — phone holds only a
  short-lived signed URL. Nova mode TTS uses the existing baked-key
  pattern already shipped in vc343.
- File/network permissions: mic permission already in the app's
  permission model for talk-to-text; live mode requests it in context,
  never at boot.
- No APK build/install until explicitly authorized (separate ask at
  implementation end); until then verification is compile-battery +
  contract tests + PC-side protocol tests against the CLI loop's
  event shapes.

## Verification plan

1. Phone compile-only battery (345 fixtures) + tool-status contract.
2. Protocol conformance: event-shape fixtures mirroring
   `mac-voice-gemini-live.py` recv/send handling; interruption flush test.
3. On-PC simulated transport test: Kotlin logic is not runnable
   off-device, so unit-level state-machine tests in the harness
   fixtures (the repo's established pattern).
4. On-device acceptance (after authorized build/install): owner talks
   in both modes, interruption works, captions match, stop leaves no
   running capture (verify mic indicator off).

## Non-goals (v1)

- Background/wake-word activation; hands-free while app closed.
- Gemini Live on phone (CLI keeps that path on Mac).
- Multi-party live audio; recording/transcript export.
- Changing the ElevenLabs agent's server-side persona/prompt.

## Open builder choices (defaults chosen, owner may override)

- VAD endpointing 800 ms; queue sizes mirror CLI constants.
- Nova-mode STT = on-device whisper leg (privacy first); cloud STT swap later if latency disappoints.
- Live card is a floating sheet over chat (not a new activity).
