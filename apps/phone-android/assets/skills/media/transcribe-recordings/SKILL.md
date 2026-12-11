---
name: transcribe-recordings
description: "Transcribe audio and video recordings into text she can search, summarise and quote."
version: 1.0.0
author: Nova
license: MIT
platforms: [android]
metadata:
  nova:
    tags: [transcribe recordings]
    category: media
    related_skills: []
---

# transcribe-recordings

## When to use

Transcribe audio and video recordings into text she can search, summarise and quote.

## How Nova runs this

Runs on: shell (her inside Linux, NovaLinux: pip speech-to-text tooling such as faster-whisper/vosk as the file size allows), device_files, download_file.

## Procedure

1. Get the file local first (device_files/download_file) and probe it in shell (duration, audio stream) before transcribing.
2. Extract audio with ffmpeg, then transcribe non-interactively in shell; work in chunks on long files and keep the chunks ordered.
3. Deliver the transcript as a file plus the summary the owner actually asked for; quote with timestamps where the tool provides them.
4. If a chunk fails, name the chunk and the reason — never smooth over a gap in the transcript.

## The limit, named
Very large models do not fit the phone: she uses the largest speech model her Linux can actually run and says which one produced the transcript.