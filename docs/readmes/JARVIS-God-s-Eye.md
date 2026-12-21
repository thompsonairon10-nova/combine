# JARVIS — God's Eye View phone interface

The dedicated full-screen JARVIS interface lives in `NovaJarvisActivity`
(`project/src/com/nova/agent/`). It hosts the managed MIT-licensed upstream
God's Eye View engine (bilawalsidhu/gods-eye-view, pinned commit in
`JARVIS-GODS-EYE.md` in Nova-Powers-CLI) in an embed-mode WebView through the
existing Nova-Powers authenticated connection; it adds no pairing.

## Screen and controls

- Interactive 3D globe (upstream Cesium engine), live public aircraft and
  satellite overlays on by default; toggles for flights, satellites, military,
  earthquakes, weather, storms, news, fires and recent imagery.
- Visual modes: normal, night vision (NVG), thermal (FLIR) and noir. NVG/FLIR/
  noir are **clearly labelled simulated visual filters** in the HUD and spoken
  replies.
- Satellite imagery toggle (Esri World Imagery keyless by default; photoreal 3D
  when the engine has a Google key, otherwise the engine falls back honestly).
- Simulated cockpit: follows a live aircraft (nearest to the camera centre or a
  busy-airspace fallback) with the upstream cockpit view.
- Live intelligence brief: USGS quakes, NOAA storms, BBC World news shown as a
  plain text panel and spoken aloud.
- Voice commands: microphone button uses Android SpeechRecognizer, sends the
  transcript to the shared command router, applies the resulting view, speaks
  the reply and can be interrupted by tapping the stop button.
- Voice settings: gear opens the JARVIS voice dialog; full settings live under
  Settings → JARVIS, including engine status/lifecycle and ElevenLabs voice
  selection/preview. JARVIS uses its own `jarvisVoiceId` key; Nova's voice is
  untouched; credentials are reused from the existing secure voice road.
- Model/assistant access: Nova's existing `jarvis` tool (tool list + chat
  dispatch) performs open/status/brief/command/engine/MCP actions; plain-chat
  "open JARVIS" / "god's eye" opens the screen. Commands issued by Nova or the
  Mac tool are queued in the shared spool and applied live by the open HUD.
- No action cards are used anywhere in the JARVIS UI.

## Honest failure states

Engine unreachable, install/start failure, session refusal, voice job failure
and feed unavailability are shown as plain text in the HUD/settings and never
covered by fake data or a substitute voice.
