#!/bin/bash
# Nova live voice: quota-free local loop (Whisper + Muse + local TTS).
set -u
ROOT="${HOME}/nova"
echo "🔴 LOCAL LIVE — quota-free. Talk after the pause; Ctrl-C to end."
cd "$ROOT" && exec /usr/bin/python3 local-voice-loop.py
