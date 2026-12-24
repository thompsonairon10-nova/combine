# NovaPhone Live Voice Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (native, same session — owner directed execution; tasks are tightly coupled through one engine seam).

**Goal:** Make the CLI live loop usable inside the NovaPhone app with a per-session switch: ElevenLabs agent mode (exact CLI protocol) or Nova-brain mode (full Nova), reusing Powers' existing machinery (signed-URL mint, hearing leg, TTS).

**Architecture:** Implement two real `NovaRealtimeClient.Engine` engines behind the existing seam — an ElevenLabs websocket engine (wss to ConvAI, signed URL minted via the existing `nova_powers_elevenlabs` MCP tool so the key stays on the Mac) and a Nova engine (AudioRecord + VAD → existing on-device whisper leg → existing chat turn → existing sentence-chunked TTS). `NovaLiveService` already provides FGS, audio mode, transcript landing, barge-in stopper, and state machine; it gains a mode selector instead of the loopback-only gate.

**Tech Stack:** Kotlin/Android (AudioRecord/AudioTrack, SSLSocket wss client adapted from NovaLink's RFC6455 client), org.json, existing NovaMcp/NovaVoiceStack/NovaElevenLabs roads.

**Spec:** `docs/superpowers/specs/2026-12-23-phone-live-voice-design.md`

## Global Constraints

- No pairing/NovaLink/MCP-connection changes; signed URL minted via existing `nova_powers_elevenlabs` tool (key never leaves the Mac).
- No APK build/install without separate authorization; verification = compile battery + contract/protocol fixtures.
- Manual start only (owner tap); mic released on stop; RECORD_AUDIO requested in context.
- Approval gates unchanged: live voice makes no tool/write calls itself in v1 beyond the chat turn the owner speaks.
- Mirror identical file to Combine phone tree (repo-sync parity).

## Review Focus

- PC offline at live start → ElevenLabs mint fails → must fall back to Nova mode with a named notice, never a dead pill.
- Talking over Nova (barge-in) during TTS playback → playback stops within one sentence chunk, transcript still lands.
- Long owner utterance (>60 s) → VAD segmentation must not truncate mid-thought readings (segment cap + continuation join).
- WSS to ElevenLabs requires masked client frames + `convai` subprotocol; unmasked frames get closed by server — first-frame handshake test pins this.
- ElevenLabs quota/blocked or whisper-not-ready → named error in live card + journal, session refuses honestly (no fake LISTENING).

---

### Task 1: WSS client for ElevenLabs (TLS generalization of NovaLink's ws)

**Files:**
- Create: `project/src/com/nova/agent/NovaLiveWss.kt`
- Modify: none (new file; pattern copied from `NovaLink.kt` LinkSession frame code with `SSLSocketFactory` + subprotocol + masked client frames)
- Test: `tests/fixtures/LiveWssFixture.kt` (compiled by compile-only battery)

**Interfaces:**
- Produces: `object NovaLiveWss { class Client(url: String, subprotocol: String?, headers: Map<String,String>) { fun connect(timeoutMs: Int): Boolean; fun sendText(String): Boolean; fun sendBinary(ByteArray): Boolean; var onText: ((String) -> Unit)?; var onBinary: ((ByteArray) -> Unit)?; var onClose: ((String) -> Unit)?; fun close() } }`
- Consumes: nothing.

- [ ] Step 1: Fixture test — frame encode/decode round-trip incl. masking bit + payload len 126/127 forms; URL parse (wss://host/path?query) splitting.
- [ ] Step 2: Run compile-only battery → fixture fails (unresolved NovaLiveWss).
- [ ] Step 3: Implement minimal RFC6455 client over SSLSocket: HTTP Upgrade with `Sec-WebSocket-Protocol: convai` when requested, masked sends, fragmented-message reassembly, ping→pong auto-reply, close handshake.
- [ ] Step 4: Compile battery PASS.

### Task 2: Audio engine primitives (capture, playback, VAD)

**Files:**
- Create: `project/src/com/nova/agent/NovaLiveAudio.kt`
- Test: `tests/fixtures/LiveVadFixture.kt`

**Interfaces:**
- Produces: `object NovaLiveAudio { fun rmsPcm16(block: ByteArray): Int; class Vad(vararg params) { fun accept(block: ByteArray): VadEvent } ; enum VadEvent { SILENCE, SPEECH_START, SEGMENT_READY } ... }` plus `Capture` (AudioRecord 16 kHz mono, callback per ~64 ms block, `start()/stop()/setMuted(Boolean)`) and `Player` (AudioTrack 24 kHz, `write(pcm)`, `flush()`, `release()`).
- Consumes: Android media APIs only.

- [ ] Step 1: Fixture tests — RMS on known buffers (silence=0, full-scale>0), VAD: silence stays SILENCE; speech burst then 800 ms below threshold emits SEGMENT_READY exactly once; segment cap joins continuation.
- [ ] Step 2: Run battery → fail.
- [ ] Step 3: Implement VAD (energy gate + endpointing + 45 s segment cap with continuation flag) and capture/player classes with bounded queues (drop-oldest at ~0.5 s capture backlog, mirroring CLI).
- [ ] Step 4: Battery PASS.

### Task 3: ElevenLabs engine (CLI-faithful)

**Files:**
- Create: `project/src/com/nova/agent/NovaLiveElevenLabsEngine.kt`
- Test: `tests/fixtures/LiveElevenLabsProtocolFixture.kt` (pure event-mapping tests: CLI-shaped JSON events → engine callbacks)

**Interfaces:**
- Produces: `class ElevenLabsEngine(ctx: Context, gainSignedUrl: () -> String?) : NovaRealtimeClient.Engine` — `createOffer()` mints URL via MCP (`NovaMcp.runCallMcpToolTool` with server `NovaMcp.SISTER_SERVER`, tool `nova_powers_elevenlabs`, args action=signed_url) and connects wss; sends initiation client data identical to `mac-voice-gemini-live.py`; capture loop sends `user_audio_chunk`; `audio` events → Player; `user_interrupted` → `onInterrupted` + player flush; transcripts → callbacks; `ping` handled by transport.
- Consumes: Task 1 client, Task 2 capture/player, `NovaRealtimeClient.Engine` seam.

- [ ] Step 1: Fixture tests — map canned CLI events (audio/pass-through decode of `audio_event.audio_base_64`, user_transcript, agent_response, user_interrupted, ping) to callback expectations.
- [ ] Step 2: Run battery → fail.
- [ ] Step 3: Implement engine; mint failure → `onError` with named reason (service falls back to Nova engine), never fake-connect.
- [ ] Step 4: Battery PASS.

### Task 4: Nova-brain engine (hear → think → speak pipeline)

**Files:**
- Create: `project/src/com/nova/agent/NovaLiveNovaEngine.kt`
- Test: `tests/fixtures/LiveNovaPipelineFixture.kt` (pure: segment→transcript→reply→sentence-chunks routing with fakes injected as lambdas)

**Interfaces:**
- Produces: `class NovaEngine(ctx: Context, transcribe: (File) -> String?, askNova: (String) -> String?, speakText: (String, () -> Unit) -> Unit) : NovaRealtimeClient.Engine` — SDP methods are local-handshake no-ops; capture+VAD from Task 2; SEGMENT_READY → WAV file → `transcribe` (wired to `NovaVoiceStack.transcribe`) → `onOwnerTranscript(final)` → `askNova` (wired to NovaChat sendInternal road via a callback the service supplies) → `onNovaTranscript` + `speakText` sentence-chunked; VAD speech-start during playback → stop speaking (existing `NovaVoiceStack.stopPlayback()` pair) + `onInterrupted`.
- Consumes: Task 2, `NovaVoiceStack.transcribe/speak/stopPlayback`, Engine seam, NovaRealtimeClient state machine.

- [ ] Step 1: Fixture tests with fake transcribe/ask/speak lambdas: segment→transcript→reply flow; blank transcript = no turn, no error; barge-in during speak calls stop exactly once; whisper failure names honestly, no fabricated reply.
- [ ] Step 2: Run battery → fail.
- [ ] Step 3: Implement engine + WAV writer (16 kHz PCM16 mono RIFF).
- [ ] Step 4: Battery PASS.

### Task 5: Service wiring — mode selection, fallback, settings

**Files:**
- Modify: `project/src/com/nova/agent/NovaLiveService.kt` (EngineProvider + startSession mode branch; settings key `liveMode` = `nova|elevenlabs|loopback`, default `nova`)
- Test: existing compile battery + `tests/test_tool_status_contract.py`

**Interfaces:**
- Consumes: Tasks 3–4 engines. Fallback rule: elevenlabs requested but mint/connect fails → start Nova engine and journal the named reason (visible in live card note), once per session.

- [ ] Step 1: Modify `EngineProvider.nativeEngine()` → `engineFor(ctx, mode)` returning the real engines; loopback retained for the existing self-test setting.
- [ ] Step 2: Battery + contract tests PASS.
- [ ] Step 3: Mirror all five Kotlin files byte-identical to Combine phone tree; parity check PASS.

### Task 6: Verification + knowledge + commits

- [ ] Run compile-only battery (345 fixtures), phone contract tests, Powers batteries (80/80), repo parity.
- [ ] Refresh Graphify in Nova + Combine (+ standalone unchanged unless touched).
- [ ] Commit per repo with explicit file lists; push; verify remote HEADs + GitHub parity runs.
- [ ] Report: implemented vs operational (on-device acceptance pending authorized APK build/install).

## Self-review notes

- Spec coverage: mode 1 → Task 3; mode 2 → Task 4; fallback → Task 5; manual start/settings → Task 5 (service already enforces); no-new-endpoint → Task 3 consumes existing MCP tool; verification → Task 6. On-device acceptance explicitly deferred to authorized build.
- Review-focus items map to fixture tests in Tasks 1–4 and fallback logic in Task 5.
- Type consistency: engine constructors and callback names match `NovaRealtimeClient.Engine` seam exactly.
