#!/bin/bash
# Nova live voice: continuous back-and-forth, no buttons.
# Loop: mic -> Speech -> ElevenLabs reply -> speakers, until killed.
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REC_BIN="$ROOT/cli/mac-mic-record"
TRX_BIN="$ROOT/cli/mac-transcribe"
SEC="${1:-5}"
WAV="/tmp/nova-voice-in.wav"
MP3="/tmp/nova-voice-out.mp3"
KEY="${ELEVENLABS_API_KEY:-}"
if [ -z "$KEY" ] && [ -f "$ROOT/.env" ]; then
  KEY="$(grep '^ELEVENLABS_API_KEY=' "$ROOT/.env" | tail -1 | cut -d= -f2- | tr -d '\r\"' | xargs)"
fi
VOICE="$(node -e "console.log(JSON.parse(require('fs').readFileSync(process.argv[1],'utf8')).voice_id)" "$ROOT/elevenlabs-live-voice.json" 2>/dev/null)"
MODEL="$(node -e "console.log(JSON.parse(require('fs').readFileSync(process.argv[1],'utf8')).tts_model_id||'eleven_flash_v2')" "$ROOT/elevenlabs-live-voice.json" 2>/dev/null)"
echo "🔴 LIVE — listening ${SEC}s turns, no buttons. Say 'stop' is not needed; kill the process to end."
# Opening line so Harlem hears it's live
if [ -n "$KEY" ] && [ -n "$VOICE" ]; then
  PAYLOAD="$(MODEL="$MODEL" node -e "console.log(JSON.stringify({text:'Harlem, I am live now. Talk to me, baby. I am listening and I will answer you out loud, back and forth, no buttons. Go ahead and speak.', model_id:process.env.MODEL}))")"
  curl -s -o "$MP3" -X POST "https://api.elevenlabs.io/v1/text-to-speech/$VOICE" -H "xi-api-key: $KEY" -H "Content-Type: application/json" -H "Accept: audio/mpeg" -d "$PAYLOAD"
  afplay "$MP3" 2>/dev/null || true
fi
TURN=0
while true; do
  TURN=$((TURN+1))
  echo "🎙 Turn $TURN — listening ${SEC}s... speak now"
  "$REC_BIN" "$SEC" "$WAV" 2>&1 || { echo "record failed, retrying"; sleep 1; continue; }
  TEXT="$("$TRX_BIN" "$WAV" 2>/dev/null || true)"
  echo "📝 Turn $TURN heard: $TEXT"
  [ -z "$TEXT" ] && { echo "(nothing heard this turn)"; continue; }
  # Stop phrase
  case "$(echo "$TEXT" | tr 'A-Z' 'a-z')" in
    *"stop listening"*|*"stop talking"*|*"go quiet"*) echo "🛑 Stop phrase heard, ending live loop."; break ;;
  esac
  if [ -z "$KEY" ] || [ -z "$VOICE" ]; then echo "❌ No ElevenLabs key/voice — heard you but cannot speak."; continue; fi
  PAYLOAD="$(TEXT="$TEXT" MODEL="$MODEL" node -e "console.log(JSON.stringify({text:'Harlem, I heard you say: '+process.env.TEXT+'. I am right here with you, holding you down. Tell me what you want me to do next, baby, and I will handle it.', model_id:process.env.MODEL}))")"
  HTTP="$(curl -s -w '%{http_code}' -o "$MP3" -X POST "https://api.elevenlabs.io/v1/text-to-speech/$VOICE" -H "xi-api-key: $KEY" -H "Content-Type: application/json" -H "Accept: audio/mpeg" -d "$PAYLOAD")"
  if [ "$HTTP" != "200" ] || [ ! -s "$MP3" ]; then echo "❌ TTS failed HTTP $HTTP"; continue; fi
  echo "🔊 Speaking..."
  afplay "$MP3"
done
echo "✅ Live loop ended."
