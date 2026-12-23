#!/usr/bin/env python3
"""Nova Gemini-Live style full-duplex voice (ElevenLabs Conversational AI).

Unlike mac-voice-live.sh (5s record -> transcribe -> reply turns, back-and-forth one turn at a time),
this keeps ONE websocket open: continuous mic audio out, continuous agent
audio in, with server-side turn-taking + interruption (talk over Nova and
she stops, like Gemini Live).

Deps: pip3 install websockets sounddevice
Key: ELEVENLABS_API_KEY from ~/nova/.env (server-side only, never logged).
Agent: ~/nova/elevenlabs-live-voice.json (agent_id, 16000 Hz PCM16).
"""
import asyncio, base64, json, os, sys, urllib.parse, urllib.request, queue, threading

import numpy as np
import sounddevice as sd
import websockets

ROOT = os.path.expanduser("~/nova")
SR = 16000
OUT_SR = 24000  # agent output PCM (patched via agent config below)
BLOCK = 1024  # ~64ms at 16kHz for lower capture latency

def load_key():
    if os.environ.get("ELEVENLABS_API_KEY"):
        return os.environ["ELEVENLABS_API_KEY"]
    for line in open(os.path.join(ROOT, ".env")):
        if line.startswith("ELEVENLABS_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    return ""

def signed_url():
    cfg = json.load(open(os.path.join(ROOT, "elevenlabs-live-voice.json")))
    url = ("https://api.elevenlabs.io/v1/convai/conversation/get-signed-url?agent_id="
           + urllib.parse.quote(cfg["agent_id"]))
    req = urllib.request.Request(url, headers={"xi-api-key": load_key(), "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        u = json.loads(r.read().decode())["signed_url"]
        return u + ("&" if "?" in u else "?") + "source=js_sdk&version=1.42.0"

# Outgoing mic -> ws / incoming ws audio -> speaker
to_ws: "queue.Queue[bytes]" = queue.Queue(maxsize=8)  # at most ~512ms of microphone backlog
to_spk: "queue.Queue[bytes]" = queue.Queue(maxsize=400)
stop = threading.Event()

_mic_n = 0
def mic_cb(indata, frames, time_info, status):
    global _mic_n
    if status:
        print(f"[mic] {status}", flush=True)
    _mic_n += 1
    if _mic_n % 32 == 0:
        try:
            arr = np.frombuffer(bytes(indata), dtype=np.int16)
            rms = int(np.sqrt(np.mean(arr.astype(np.float64) ** 2))) if arr.size else 0
            print(f"[mic] level rms={rms} peak={int(np.max(np.abs(arr)))}", flush=True)
        except Exception:
            pass
    try:
        to_ws.put_nowait(bytes(indata))
    except queue.Full:
        try: to_ws.get_nowait()
        except queue.Empty: pass
        to_ws.put_nowait(bytes(indata))

_spk_buf = bytearray()

def spk_cb(outdata, frames, time_info, status):
    while True:
        try:
            _spk_buf.extend(to_spk.get_nowait())
        except queue.Empty:
            break
    n = min(len(_spk_buf) // 2, frames)
    if n > 0:
        outdata[:n, 0] = np.frombuffer(bytes(_spk_buf[:n * 2]), dtype=np.int16)
        del _spk_buf[:n * 2]
    if n < frames:
        outdata[n:, 0] = 0

async def send_loop(ws):
    while not stop.is_set():
        try:
            pcm = await asyncio.to_thread(to_ws.get, True, 0.2)
        except queue.Empty:
            continue
        try:
            await ws.send(json.dumps({"user_audio_chunk": base64.b64encode(pcm).decode()}))
        except Exception:
            break

def _evt(ev, event_key, field):
    d = ev.get(event_key)
    if isinstance(d, dict):
        return d.get(field) or ""
    return ev.get(event_key) if isinstance(ev.get(event_key), str) else ""

async def recv_loop(ws):
    async for msg in ws:
        try:
            ev = json.loads(msg)
        except Exception:
            continue
        t = ev.get("type", "")
        if t == "audio":
            try:
                ae = ev.get("audio_event") or {}
                b64 = ae.get("audio_base_64") if isinstance(ae, dict) else None
                if not b64 and isinstance(ev.get("audio"), dict):
                    b64 = ev["audio"].get("audio_base_64")
                if not b64 and isinstance(ev.get("audio"), str):
                    b64 = ev["audio"]
                pcm = base64.b64decode(b64)
                to_spk.put_nowait(pcm)
            except Exception as e:
                print(f"[audio decode] {e} keys={list(ev.keys())} audio_event_type={type(ev.get('audio_event'))}", flush=True)
        elif t == "user_interrupted":
            print("✋ interrupted — flushing Nova's audio", flush=True)
            while not to_spk.empty():
                try: to_spk.get_nowait()
                except queue.Empty: break
        elif t == "agent_response":
            print(f"🤖 {_evt(ev, 'agent_response_event', 'response')}", flush=True)
        elif t == "user_transcript":
            print(f"👤 {_evt(ev, 'user_transcript_event', 'transcript')}", flush=True)
        elif t == "ping":
            await ws.send(json.dumps({"type": "pong", "event_id": (ev.get("ping_event") or {}).get("event_id")}))
        elif t in ("conversation_initiation_metadata", "interruption_metadata"):
            pass
        else:
            print(f"[{t}]", flush=True)

async def main():
    url = signed_url()
    print("🔴 LIVE (Gemini-Live style) — full-duplex, talk over me and I stop. Ctrl-C to end.", flush=True)
    async with websockets.connect(url, max_size=10_000_000, subprotocols=["convai"]) as ws:
        await ws.send(json.dumps({"type": "conversation_initiation_client_data", "source_info": {"source": "js_sdk", "version": "1.42.0"}}))
        with sd.InputStream(samplerate=SR, channels=1, dtype="int16", blocksize=BLOCK,
                            callback=mic_cb) as _in, \
             sd.OutputStream(samplerate=OUT_SR, channels=1, dtype="int16", blocksize=BLOCK,
                             callback=spk_cb) as _out:
            await asyncio.gather(send_loop(ws), recv_loop(ws))

if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        stop.set(); print("\n✅ Live ended.", flush=True)
