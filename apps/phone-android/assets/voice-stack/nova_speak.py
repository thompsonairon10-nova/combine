#!/usr/bin/env python3
"""Nova's speaking leg: text in (performance tags intact), WAV out.

Usage: nova_speak.py <in.txt> <out.wav>
The engine of record is Chatterbox-Nano (110M, the on-device
form) — the [pause]-family tags in the text are its
performance marks and ride through untouched. If the Nano
weights are absent, the leg falls back to Kokoro (tags
stripped — Kokoro would read them aloud). Exit code is
non-zero when nothing could be rendered, so the app side
falls back to the phone's speech engine and says so.
"""
import os
import re
import sys

STACK = os.path.dirname(os.path.abspath(__file__))
MODELS = os.path.join(STACK, "models")
TAG_RE = re.compile(r"\[(pause|laugh|sigh|gasp|whisper|breath|chuckle|clear throat)\]", re.I)


def speak_chatterbox(text: str, out_wav: str) -> bool:
    from chatterbox.tts import ChatterboxTTS

    model = ChatterboxTTS.from_pretrained(device="cpu")
    wav = model.generate(text)
    import torchaudio

    torchaudio.save(out_wav, wav, model.sr)
    return True


def speak_kokoro(text: str, out_wav: str) -> bool:
    from kokoro import KPipeline
    import soundfile as sf

    pipeline = KPipeline(lang_code="a")
    plain = TAG_RE.sub(" ", text)
    chunks = []
    for _gs, _ps, audio in pipeline(plain, voice="af_heart"):
        chunks.append(audio)
    if not chunks:
        return False
    import numpy as np

    sf.write(out_wav, np.concatenate(chunks), 24000)
    return True


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: nova_speak.py <in.txt> <out.wav>", file=sys.stderr)
        return 2
    in_txt, out_wav = sys.argv[1], sys.argv[2]
    with open(in_txt, encoding="utf-8") as fh:
        text = fh.read().strip()
    if not text:
        return 1
    nano_dir = os.path.join(MODELS, "chatterbox-nano")
    if os.path.isdir(nano_dir):
        try:
            if speak_chatterbox(text, out_wav):
                return 0
        except Exception as exc:
            print(f"chatterbox leg failed: {exc}", file=sys.stderr)
    try:
        if speak_kokoro(text, out_wav):
            return 0
    except Exception as exc:
        print(f"kokoro leg failed: {exc}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
