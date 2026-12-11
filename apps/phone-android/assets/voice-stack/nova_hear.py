#!/usr/bin/env python3
"""Nova's hearing leg: WAV in, transcript JSON out.

Usage: nova_hear.py <in.wav> <out.json>
Writes {"text": "...", "error": "..."} — empty text with an
empty error means no speech found; a non-empty error names
why the leg itself failed, so the app side can tell a broken
ear from a quiet room (the app reads empty text as "no
hearing" either way; the error word is how a failure gets
named instead of standing as silence).
The model is the local faster-whisper model the setup leg
downloaded into ~/nova-voice/models/ (the pinned Whisper
record's class: local, offline after setup). Nothing leaves
the phone.
"""
import json
import os
import sys

STACK = os.path.dirname(os.path.abspath(__file__))
MODEL_DIR = os.path.join(STACK, "models", "whisper")


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: nova_hear.py <in.wav> <out.json>", file=sys.stderr)
        return 2
    in_wav, out_json = sys.argv[1], sys.argv[2]
    text = ""
    error = ""
    try:
        from faster_whisper import WhisperModel

        model = WhisperModel(MODEL_DIR, device="cpu", compute_type="int8")
        segments, _info = model.transcribe(in_wav, beam_size=1, vad_filter=True)
        text = " ".join(seg.text.strip() for seg in segments).strip()
    except Exception as exc:  # the app side reads empty as "no hearing"
        print(f"hear leg failed: {exc}", file=sys.stderr)
        error = str(exc)
        text = ""
    with open(out_json, "w", encoding="utf-8") as fh:
        json.dump({"text": text, "error": error}, fh)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
