#!/usr/bin/env bash
# Nova talk-back stack setup — runs in her Linux, from
# ~/nova-voice/ (deployed there by the app from
# assets/voice-stack/). Idempotent: safe to re-run; each leg
# checks before it downloads.
#
# What it installs: the pinned faster-whisper runtime and the
# local Whisper small model. Speaking is ElevenLabs-only and
# runs through nova_eleven.py; no second speech engine or its
# weights are installed here.
#
# It writes the readiness record (stack.json) LAST, and only
# with the legs it actually verified — a leg that failed is
# recorded not-ready, never wished ready.
set -u
cd "$(dirname "$0")"
STACK="$PWD"
mkdir -p "$STACK/models"
LOG="$STACK/setup.log"
exec >>"$LOG" 2>&1
echo "=== voice stack setup $(date -u +%FT%TZ) ==="

# Clear any old ready claim before touching its runtime. If the
# process dies halfway through setup, the app must not trust a
# stale record from a previously working installation.
printf '%s\n' '{"installed":true,"hearReady":false,"speakReady":false,"speakEngine":"none","hearModel":"","note":"Whisper setup is running"}' > "$STACK/stack.json.tmp"
mv "$STACK/stack.json.tmp" "$STACK/stack.json" || { echo "readiness reset FAILED"; exit 1; }

HEAR_READY=false
HEAR_MODEL=""
PY=""

# --- venv + pinned Whisper runtime ---
if [ ! -x "$STACK/venv/bin/python" ]; then
  python3 -m venv "$STACK/venv" || echo "Python venv FAILED"
fi
if [ -x "$STACK/venv/bin/python" ]; then
  PY="$STACK/venv/bin/python"
  "$PY" -m pip install --quiet -r "$STACK/requirements.txt" \
    && echo "Whisper packages installed" || echo "Whisper package install FAILED"
else
  echo "Whisper runtime unavailable: the stack venv could not be created"
fi

# --- bundled hearing model (payload v11+, ear lane): when the
# Whisper model already rides inside her Linux payload (usr/share/
# nova-voice/models/whisper/), seed it from there — the phone then
# never depends on a mid-setup download for her ear. The download
# leg below stands untouched for payloads without the bundled copy.
BUNDLED_MODEL=""
if [ -n "${HOME:-}" ]; then
  BUNDLED_MODEL="$(cd "$HOME/.." 2>/dev/null && pwd)/usr/share/nova-voice/models/whisper"
fi
if [ ! -f "$STACK/models/whisper/model.bin" ] && [ -n "$BUNDLED_MODEL" ] && [ -f "$BUNDLED_MODEL/model.bin" ]; then
  echo "seeding the Whisper hearing model from the bundled copy in her Linux…"
  mkdir -p "$STACK/models/whisper"
  cp "$BUNDLED_MODEL/model.bin" "$BUNDLED_MODEL/tokenizer.json" "$BUNDLED_MODEL/vocabulary.txt" "$BUNDLED_MODEL/config.json" "$STACK/models/whisper/" \
    && echo "bundled hearing model seeded" || echo "bundled model seed FAILED"
fi

# --- hearing model (faster-whisper small, ~460 MB) ---
if [ ! -f "$STACK/models/whisper/model.bin" ]; then
  echo "downloading the Whisper hearing model (~460 MB)…"
  if [ -n "$PY" ]; then
    "$PY" - <<'EOF' || echo "Whisper model download FAILED"
from huggingface_hub import snapshot_download
snapshot_download("Systran/faster-whisper-small", local_dir="models/whisper")
EOF
  else
    echo "Whisper model download FAILED: the stack's Python runtime is unavailable"
  fi
fi
if [ -f "$STACK/models/whisper/model.bin" ] && [ -n "$PY" ]; then
  # A model file alone does not prove the runtime is installed.
  # Load the local model once so the app never records a false
  # ready state that would turn every dictation into silence.
  if "$PY" - "$STACK/models/whisper" <<'EOF'
import sys
from faster_whisper import WhisperModel
WhisperModel(sys.argv[1], device="cpu", compute_type="int8")
EOF
  then
    HEAR_READY=true
    HEAR_MODEL="faster-whisper small (local)"
    echo "Whisper runtime and local model verified"
  else
    echo "Whisper runtime/model verification FAILED"
  fi
elif [ -f "$STACK/models/whisper/model.bin" ]; then
  echo "Whisper runtime verification FAILED: Python environment is unavailable"
fi

# --- readiness record (the app side's one truth) ---
python3 - "$HEAR_READY" "$HEAR_MODEL" <<'EOF'
import json, sys
hear, model = sys.argv[1] == "true", sys.argv[2]
rec = {
    "installed": True,
    "hearReady": hear,
    "speakReady": False,
    "speakEngine": "none",
    "hearModel": model,
    "note": "Whisper runtime and model verified" if hear else "Whisper is not ready; see setup.log",
}
with open("stack.json.tmp", "w", encoding="utf-8") as fh:
    json.dump(rec, fh)
import os
os.replace("stack.json.tmp", "stack.json")
print("readiness record written:", rec)
EOF
echo "=== setup done ==="
