#!/usr/bin/env python3
"""Nova's ElevenLabs speaking leg: job JSON in, MP3 chunks out.

Usage: nova_eleven.py <job.json> <out.json>

The job file is the TRANSIENT per-job input the phone side
writes into ~/nova-voice/ for this one utterance (the same
channel hear-in.wav rides): {"api_key": "...", "voice_id":
"...", "model_id": "eleven_flash_v2_5", "speed": 1.0,
"chunks": ["...", "..."]}. It carries the baked ElevenLabs
key for this job only. This script reads it, DELETES it
immediately, and never writes the key anywhere else — not
to the manifest, not to a log, not to stderr.

One job synthesizes ALL the utterance's sentence chunks
(one bridge crossing per utterance, not per chunk). Each
chunk POSTs to api.elevenlabs.io with stdlib urllib and
lands as eleven-out-<n>.mp3 beside the manifest. The
manifest (out.json) is {"files": ["eleven-out-0.mp3", ...],
"error": ""} — a non-empty error names why the leg failed
(HTTP status or the road's own failure), so the phone side
can name it honestly instead of falling back to any other
voice. There is no other voice.
"""
import json
import os
import sys
import urllib.error
import urllib.request

API_BASE = "https://api.elevenlabs.io/v1/text-to-speech/"
STACK = os.path.dirname(os.path.abspath(__file__))


def synthesize(api_key: str, voice_id: str, model_id: str, speed: float, text: str) -> bytes:
    body = json.dumps(
        {
            "text": text,
            "model_id": model_id,
            "voice_settings": {
                "stability": 0.5,
                "similarity_boost": 0.75,
                "speed": speed,
            },
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        API_BASE + voice_id,
        data=body,
        method="POST",
        headers={
            "xi-api-key": api_key,
            "Content-Type": "application/json",
            "Accept": "audio/mpeg",
        },
    )
    with urllib.request.urlopen(req, timeout=60) as resp:
        return resp.read()


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: nova_eleven.py <job.json> <out.json>", file=sys.stderr)
        return 2
    job_path, out_path = sys.argv[1], sys.argv[2]
    files = []
    error = ""
    job = None
    try:
        with open(job_path, "r", encoding="utf-8") as fh:
            job = json.load(fh)
    except Exception as exc:  # the manifest below names it
        error = f"job input unreadable: {exc}"
    finally:
        # The job file carries the key: it dies the moment it
        # has been read (and even when it could not be read),
        # before any network work happens.
        try:
            os.remove(job_path)
        except OSError:
            pass
    if job is not None and not error:
        api_key = str(job.get("api_key", ""))
        voice_id = str(job.get("voice_id", ""))
        model_id = str(job.get("model_id", "eleven_flash_v2_5"))
        try:
            speed = float(job.get("speed", 1.0))
        except (TypeError, ValueError):
            speed = 1.0
        chunks = [str(c) for c in job.get("chunks", []) if str(c).strip()]
        if not api_key:
            error = "no ElevenLabs key in the job input"
        elif not chunks:
            error = "no text chunks in the job input"
        else:
            try:
                for i, chunk in enumerate(chunks):
                    audio = synthesize(api_key, voice_id, model_id, speed, chunk)
                    if not audio:
                        error = "no audio returned"
                        break
                    name = f"eleven-out-{i}.mp3"
                    with open(os.path.join(STACK, name), "wb") as fh:
                        fh.write(audio)
                    files.append(name)
            except urllib.error.HTTPError as exc:
                error = f"HTTP {exc.code}"
                files = []
            except Exception as exc:  # named, never swallowed
                error = f"{type(exc).__name__}: {exc}"
                files = []
        # The key's last in-memory copy goes before the
        # manifest is written; it never reaches disk again.
        api_key = ""
        job = None
    with open(out_path, "w", encoding="utf-8") as fh:
        json.dump({"files": files, "error": error}, fh)
    # Exit zero once the result manifest has been written. The
    # Linux term runner treats a non-zero exit as a failed job and
    # Nova then cannot read the manifest's useful API error (for
    # example an expired key or a voice plan restriction). The
    # manifest carries the synthesis outcome; the process exit
    # carries only whether this bridge completed its reporting.
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
