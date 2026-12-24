#!/bin/zsh
# Speak text via hot Kokoro server (falls back to cold synth if server down)
TEXT="$1"; VOICE="${2:-af_heart}"
WAV=/tmp/nova-kokoro-out.wav
if ! curl -s --max-time 60 -X POST -H "X-Voice: $VOICE" --data-binary "$TEXT" http://127.0.0.1:17788/speak -o "$WAV"; then
  echo '[client] server down, cold synth' >&2
  /usr/local/bin/python3.12 /Users/aironthompson/nova/kokoro/kokoro-say.py "$TEXT" "$VOICE" "$WAV"
fi
afplay "$WAV"
