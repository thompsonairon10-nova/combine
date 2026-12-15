#!/usr/bin/env bash
# Nova talk-back stack setup — runs in her Linux, from
# ~/nova-voice/ (deployed there by the app from
# assets/voice-stack/). Idempotent: safe to re-run; each leg
# checks before it downloads.
#
# What it installs (sizes stated before anything downloads):
#   - a Python venv with the pinned requirements
#     (faster-whisper, chatterbox-tts, kokoro — a few hundred
#     MB of wheels)
#   - the Whisper hearing model (faster-whisper "small",
#     ~460 MB) into models/whisper/
#   - the Chatterbox-Nano speaking weights (~440 MB) into
#     models/chatterbox-nano/ when the package exposes them;
#     Kokoro's weights (~330 MB) download on first use of the
#     fallback leg.
# Total first-run download: roughly 1.2 GB. Offline after.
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

HEAR_READY=false
SPEAK_READY=false
SPEAK_ENGINE="none"
HEAR_MODEL=""

# --- venv + pinned packages ---
if [ ! -x "$STACK/venv/bin/python" ]; then
  python3 -m venv "$STACK/venv" || { echo "venv failed"; }
fi
if [ -x "$STACK/venv/bin/pip" ]; then
  "$STACK/venv/bin/pip" install --quiet --upgrade pip
  "$STACK/venv/bin/pip" install --quiet -r "$STACK/requirements.txt" \
    && echo "packages installed" || echo "package install FAILED"
fi
PY="$STACK/venv/bin/python"
[ -x "$PY" ] || PY="$(command -v python3)"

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
  "$PY" - <<'EOF' || echo "whisper download FAILED"
from huggingface_hub import snapshot_download
snapshot_download("Systran/faster-whisper-small", local_dir="models/whisper")
EOF
fi
if [ -f "$STACK/models/whisper/model.bin" ]; then
  HEAR_READY=true
  HEAR_MODEL="faster-whisper small (local)"
fi

# --- speaking weights (Chatterbox-Nano, ~440 MB) ---
if [ ! -d "$STACK/models/chatterbox-nano" ]; then
  echo "downloading the Chatterbox-Nano speaking weights (~440 MB)…"
  "$PY" - <<'EOF' || echo "chatterbox download FAILED"
from huggingface_hub import snapshot_download
snapshot_download("ResembleAI/chatterbox-nano", local_dir="models/chatterbox-nano")
EOF
fi
if [ -d "$STACK/models/chatterbox-nano" ]; then
  SPEAK_READY=true
  SPEAK_ENGINE="chatterbox-nano"
fi

# --- readiness record (the app side's one truth) ---
"$PY" - "$HEAR_READY" "$SPEAK_READY" "$SPEAK_ENGINE" "$HEAR_MODEL" <<'EOF'
import json, sys
hear, speak, engine, model = sys.argv[1] == "true", sys.argv[2] == "true", sys.argv[3], sys.argv[4]
rec = {
    "installed": True,
    "hearReady": hear,
    "speakReady": speak,
    "speakEngine": engine,
    "hearModel": model,
    "note": "set up by setup-voice-stack.sh",
}
with open("stack.json", "w", encoding="utf-8") as fh:
    json.dump(rec, fh)
print("readiness record written:", rec)
EOF
echo "=== setup done ==="
