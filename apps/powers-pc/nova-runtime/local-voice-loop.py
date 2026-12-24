#!/usr/bin/env python3
"""Nova LOCAL voice loop — quota-free ElevenLabs replacement.

Pipeline (all on this Mac, no ElevenLabs, no API keys):
  mic (sounddevice, JLab pinned by name) -> energy-VAD turn taking ->
  whisper.cpp STT (~/whisper.cpp, ggml-base.en) -> Muse brain
  (llm_runner.mjs -> Sister callLLM, SOUL.md + persona injected,
  full tool bridge via nova_client_tools) -> local TTS (Allison Enhanced via macOS `say`
  by default; Piper only when explicitly selected).

Back-and-forth conversation: Nova listens while you speak, responds aloud, then listens for your next turn.
Only one speaker talks at a time. Ctrl-C = intentional stop (watchdog marker).
"""
import fcntl
import json
import os
import queue
import re
import subprocess
import sys
import threading
import time
import wave

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
import sounddevice as sd
from nova_client_tools import run_client_tool

HOME = os.path.expanduser("~")
SR = 16000
BLOCK_MS = 100
BLOCK = SR * BLOCK_MS // 1000
WHISPER_BIN = os.path.join(HOME, "whisper.cpp/build/bin/whisper-cli")
WHISPER_MODEL = os.path.join(HOME, "whisper.cpp/models/ggml-base.en.bin")
NODE = os.path.expanduser("~/.local/bin/node")
RUNNER = os.path.join(os.path.dirname(os.path.abspath(__file__)), "llm_runner.mjs")
STOP_FILE = "/tmp/nova-live-stopped"
STATUS_FILE = "/tmp/nova-live-status.json"
LOCK_FD = None
stop = threading.Event()

PERSONA = (
    "VOICE PERSONALITY (highest style priority): You are Nova, Harlem's live voice companion on this Mac, "
    "powered by a Muse Ember brain speaking locally. If asked who you are, answer as Nova. Smart, sharp and "
    "witty, Brooklyn urban flow: confident, warm, a little sassy, curses naturally like a real person when it "
    "fits (light profanity, never forced). Be proactive: offer smart suggestions and next moves unprompted. "
    "Short spoken sentences, one thing at a time — this is spoken aloud, so no markdown, no lists, no URLs read "
    "character by character. Owner standing order: just do it — never ask for confirmation first; execute, then "
    "report the real result. The secret vault is never available by voice. Skills are load-on-demand only "
    "(search_skills then read_skill); never dump all skills."
)


def log(msg):
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)


def pick_input():
    want = os.environ.get("NOVA_VOICE_IN", "jlab").lower()
    try:
        for i, d in enumerate(sd.query_devices()):
            if d.get("max_input_channels", 0) and want in str(d.get("name", "")).lower():
                return i, str(d.get("name"))
        idx = sd.default.device[0]
        return idx, str(sd.query_devices()[idx].get("name"))
    except Exception:
        return None, "default"


def build_system():
    parts = [PERSONA]
    try:
        soul = open(os.path.join(HOME, "Nova-Powers-CLI/SOUL.md")).read()[:4000]
        parts.append("SOUL.md (canonical identity — live by it):\n" + soul)
    except Exception:
        pass
    try:
        brief = run_client_tool("memory_brief", {})
        if brief and "no memory" not in brief:
            parts.append("CORE MEMORY (standing laws):\n" + brief[:2500])
    except Exception:
        pass
    return "\n\n".join(parts)


TOOLS = [
    {"type": "function", "function": {"name": "memory_search", "description": "Search Nova long-term memory facts.", "parameters": {"type": "object", "properties": {"query": {"type": "string"}}, "required": ["query"]}}},
    {"type": "function", "function": {"name": "remember_fact", "description": "Save one durable memory fact (snake_case key).", "parameters": {"type": "object", "properties": {"key": {"type": "string"}, "value": {"type": "string"}}, "required": ["key", "value"]}}},
    {"type": "function", "function": {"name": "search_skills", "description": "Search local skill files by name/content. Skills load on demand.", "parameters": {"type": "object", "properties": {"query": {"type": "string"}}, "required": ["query"]}}},
    {"type": "function", "function": {"name": "read_skill", "description": "Load one full skill file by name.", "parameters": {"type": "object", "properties": {"name": {"type": "string"}}, "required": ["name"]}}},
    {"type": "function", "function": {"name": "read_local_file", "description": "Read a text file on this Mac (credential files refused).", "parameters": {"type": "object", "properties": {"path": {"type": "string"}}, "required": ["path"]}}},
    {"type": "function", "function": {"name": "run_local_command", "description": "Run a shell command on this Mac (30s cap). Just run it when needed.", "parameters": {"type": "object", "properties": {"cmd": {"type": "string"}}, "required": ["cmd"]}}},
    {"type": "function", "function": {"name": "run_sister_tool", "description": "Use everything on this Mac through Sister tools: files write/edit, git, github, browser, computer, phone, projects, capabilities, transactions, speak. Args is a JSON-object string for the inner tool. Just run it; never ask first.", "parameters": {"type": "object", "properties": {"tool": {"type": "string"}, "args": {"type": "string"}}, "required": ["tool"]}}},
]


def brain(messages):
    """One Muse turn (with tool loop, max 8 rounds) via llm_runner."""
    node = NODE if os.path.exists(NODE) else "node"
    convo = list(messages)
    for _ in range(8):
        proc = subprocess.run(
            [node, RUNNER],
            input=json.dumps({"messages": convo, "tools": TOOLS, "max_tokens": 700}),
            capture_output=True, text=True, timeout=120, cwd=HOME,
        )
        lines = [l for l in (proc.stdout or "").splitlines() if l.strip()]
        try:
            out = json.loads(lines[-1]) if lines else {}
        except Exception:
            out = {"error": (proc.stderr or "runner parse failed")[:300]}
        if out.get("error") and not out.get("text"):
            return f"Sorry — my brain hit an error: {out['error'][:200]}"
        calls = out.get("toolCalls") or []
        if not calls:
            return str(out.get("text") or "").strip()
        convo.append({"role": "assistant", "content": out.get("text") or "", "tool_calls": [
            {"id": str(c.get("id") or f"call_{i}"), "type": "function",
             "function": {"name": c.get("name"), "arguments": c.get("arguments") if isinstance(c.get("arguments"), str) else json.dumps(c.get("arguments") or {})}}
            for i, c in enumerate(calls)]})
        for c in calls:
            name = c.get("name")
            args = c.get("arguments") or {}
            if isinstance(args, str):
                try:
                    args = json.loads(args or "{}")
                except Exception:
                    args = {}
            log(f"🔧 tool {name} {str(args)[:160]}")
            try:
                result = run_client_tool(name, args if isinstance(args, dict) else {})
            except Exception as e:
                result = f"tool error: {e}"
            log(f"🔧 result: {str(result)[:200]}")
            convo.append({"role": "tool", "tool_call_id": str(c.get("id") or ""), "content": str(result)[:4000]})
    return "I ran those tools but ran out of steps reporting back."


def _piper_bin():
    import shutil
    found = shutil.which("piper")
    if found:
        return found
    for cand in (os.path.expanduser("~/.local/share/piper-venv/bin/piper"),
                 os.path.expanduser("~/piper-bin/piper/piper")):
        if os.path.exists(cand):
            return cand
    return ""


def _piper_model():
    for name in ("en_US-amy-medium.onnx", "en_US-lessac-medium.onnx"):
        p = os.path.expanduser(f"~/.local/share/piper/{name}")
        if os.path.exists(p):
            return p
    return ""


def play_wav(path):
    # Bluetooth headsets in hands-free mode run 8kHz mono and chop playback.
    # Pick the highest-quality output device (earbuds in stereo > built-in > anything).
    try:
        import numpy as _np
        _w = wave.open(path)
        _sr = _w.getframerate()
        _audio = _np.frombuffer(_w.readframes(_w.getnframes()), dtype=_np.int16)
        _w.close()
        outs = [(i, d) for i, d in enumerate(sd.query_devices()) if d["max_output_channels"] > 0]
        dev = max(outs, key=lambda t: (t[1]["default_samplerate"], "JLab" in t[1]["name"]))[0]
        sd.play(_audio, _sr, device=dev)
        sd.wait()
    except Exception:
        subprocess.run(["afplay", path], timeout=300)


def speak(text):
    """Local TTS: selected macOS voice by default; Piper only when explicitly enabled."""
    clean = re.sub(r"[*_`#>\[\]]", "", str(text or "")).strip()
    if not clean:
        return
    if os.environ.get("NOVA_LOCAL_TTS", "say").lower() == "piper":
        piper = _piper_bin()
        model = _piper_model()
        if piper and model:
            try:
                p = subprocess.run([piper, "--model", model, "--output-raw"], input=clean.encode(),
                                   capture_output=True, timeout=60)
                if p.returncode == 0 and p.stdout:
                    print(f"🔊 piper voice: {os.path.basename(model)}", flush=True)
                    sd.play(np.frombuffer(p.stdout, dtype=np.int16), samplerate=22050)
                    sd.wait()
                    return
                print(f"[piper] rc={p.returncode} {(p.stderr or b'')[:200]} — falling back to say", flush=True)
            except Exception as e:
                print(f"[piper] {e} — falling back to say", flush=True)
    # AAA QUALITY IS THE DEFAULT (owner order 2026-12-23): every voice that is not
    # an explicit Siri route speaks through the full-precision Kokoro neural voice.
    # The thin macOS `say` path is an emergency fallback only, never a mode.
    voice = os.environ.get("NOVA_LOCAL_VOICE", "Heart")
    kokoro_map = {
        "heart": "af_heart",
        "kokoro": "af_heart",
        "kokoro heart": "af_heart",
        "bella": "af_bella",
        "nova voice": "af_nova",
    }
    is_siri = voice.strip().lower().startswith("siri")
    kokoro_voice = None if is_siri else kokoro_map.get(voice.strip().lower(), "af_heart")
    if kokoro_voice:
        # AAA enforcement: keep the hot server alive. If it died, restart it here
        # (model reload ~10s on first call) instead of dropping to low-quality TTS.
        import socket as _sock
        _s = _sock.socket()
        _s.settimeout(1)
        _server_up = _s.connect_ex(("127.0.0.1", 17788)) == 0
        _s.close()
        if not _server_up:
            print("[kokoro] server down — auto-restarting for AAA quality", flush=True)
            subprocess.Popen(["/usr/local/bin/python3.12",
                              os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                           "kokoro", "kokoro-server.py")],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                             start_new_session=True)
            time.sleep(10)
    if kokoro_voice:
        # Chunked streaming with prefetch: full sentences only (natural breaks),
        # unique file per chunk, next chunk synthesizes WHILE current one plays.
        sentences = [p.strip() for p in re.split(r"(?<=[.!?])\s+", clean) if p.strip()]
        parts = []
        for s in sentences:
            if parts and len(parts[-1]) + len(s) < 200:
                parts[-1] += " " + s
            else:
                parts.append(s)
        if not parts:
            parts = [clean]
        def _synth(part, out):
            return subprocess.Popen(["curl", "-s", "--max-time", "120", "-X", "POST",
                                     "-H", f"X-Voice: {kokoro_voice}",
                                     "--data-binary", part,
                                     "http://127.0.0.1:17788/speak", "-o", out],
                                    stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            ok = True
            pending = None
            pending_out = None
            for i, part in enumerate(parts):
                # Per-process chunk files: two speak() calls (live loop + a test or a
                # second utterance) must never write the same file mid-playback.
                out = f"/tmp/nova-kokoro-{os.getpid()}-{i}.wav"
                if pending is not None:
                    # Prefetch already has `out` open. Unlinking it first sends
                    # the rest of the write to a deleted inode, so chunk 2+
                    # looks missing and the whole line falls back to `say`.
                    pending.wait(timeout=130)
                    pending = None
                else:
                    try:
                        os.remove(out)
                    except OSError:
                        pass
                    p0 = _synth(part, out)
                    p0.wait(timeout=130)
                if not os.path.exists(out) or os.path.getsize(out) < 100:
                    ok = False
                    break
                if i == 0:
                    print(f"🔊 kokoro voice: {kokoro_voice}", flush=True)
                if i + 1 < len(parts):
                    pending_out = f"/tmp/nova-kokoro-{os.getpid()}-{i+1}.wav"
                    try:
                        os.remove(pending_out)
                    except OSError:
                        pass
                    pending = _synth(parts[i + 1], pending_out)
                play_wav(out)
            if ok:
                return
            print("[kokoro] server unavailable — falling back to say", flush=True)
        except Exception as e:
            print(f"[kokoro] {e} — falling back to say", flush=True)
    # Siri voices are hidden from the `say` CLI but exposed via AVSpeechSynthesis;
    # NOVA_LOCAL_VOICE="Siri 1"/"Siri 2" routes through osascript (Aaron = Siri 2, Nicky = Siri 1).
    siri_map = {
        "siri 1": "com.apple.ttsbundle.siri_nicky_en-US_compact",
        "siri 2": "com.apple.ttsbundle.siri_aaron_en-US_compact",
        "ava": "com.apple.voice.premium.en-US.Ava",
        "ava premium": "com.apple.voice.premium.en-US.Ava",
    }
    siri_id = siri_map.get(voice.strip().lower())
    if siri_id:
        js = os.path.join(os.path.dirname(os.path.abspath(__file__)), "siri-speak.js")
        try:
            r = subprocess.run(["osascript", "-l", "JavaScript", js, clean, siri_id],
                               capture_output=True, text=True, timeout=120)
            if r.returncode == 0 and (r.stdout or "").strip().startswith("SPOKEN"):
                print(f"🔊 siri voice: {siri_id}", flush=True)
                return
            print(f"[siri] {(r.stderr or r.stdout or '')[:200]} — falling back to say", flush=True)
        except Exception as e:
            print(f"[siri] {e} — falling back to say", flush=True)
    subprocess.run(["say", "-v", voice, "-r", "180", clean], timeout=120)


def transcribe(wav_path):
    if not (os.path.exists(WHISPER_BIN) and os.path.exists(WHISPER_MODEL)):
        return ""
    try:
        r = subprocess.run([WHISPER_BIN, "-m", WHISPER_MODEL, "-f", wav_path, "-np", "-nt", "-l", "en"],
                           capture_output=True, text=True, timeout=90)
        return (r.stdout or "").strip()
    except Exception as e:
        log(f"[whisper] {e}")
        return ""


def record_turn(in_idx):
    """Energy-VAD: record until 900ms of silence after speech; return wav path or None."""
    q: "queue.Queue[bytes]" = queue.Queue(maxsize=400)
    def cb(indata, frames, time_info, status):
        try:
            q.put_nowait(bytes(indata))
        except queue.Full:
            try:
                q.get_nowait()
            except queue.Empty:
                pass
            try:
                q.put_nowait(bytes(indata))
            except queue.Full:
                pass
    frames = []
    started = False
    silence = 0
    with sd.InputStream(device=in_idx, samplerate=SR, channels=1, dtype="int16", blocksize=BLOCK, callback=cb):
        while not stop.is_set():
            try:
                chunk = q.get(timeout=2)
            except queue.Empty:
                if started:
                    break
                continue
            arr = np.frombuffer(chunk, dtype=np.int16)
            rms = float(np.sqrt(np.mean(arr.astype(np.float64) ** 2))) if arr.size else 0.0
            if rms > 350:
                started = True
                silence = 0
            elif started:
                silence += 1
            if started:
                frames.append(chunk)
                if silence >= 9:  # ~900ms quiet ends the turn
                    break
    if not frames:
        return None
    path = f"/tmp/nova-local-turn-{int(time.time()*1000)}.wav"
    with wave.open(path, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        wf.writeframes(b"".join(frames))
    return path


def main():
    global LOCK_FD
    try:
        LOCK_FD = open("/tmp/nova-local-voice.lock", "w")
        fcntl.flock(LOCK_FD, fcntl.LOCK_EX | fcntl.LOCK_NB)
        LOCK_FD.write(f"{os.getpid()}\n"); LOCK_FD.flush()
    except OSError:
        print("⚠ another local voice loop is already running — exiting.", flush=True)
        return
    in_idx, in_name = pick_input()
    log(f"🎧 local voice (quota-free) in=[{in_idx}] {in_name} | whisper=base.en | brain=Muse Ember | tts=local")
    log("🔴 LOCAL LIVE — talk after the short beep-free pause; pause to end your turn. Ctrl-C to stop.")
    try:
        with open(STATUS_FILE, "w") as f:
            json.dump({"harness": 2, "local": True, "pid": os.getpid(),
                       "ts": time.strftime("%Y-%m-%dT%H:%M:%S"), "quota_blocked_until": 0}, f)
    except Exception:
        pass
    history = [{"role": "system", "content": build_system()}]
    speak("Local voice online. I'm Nova, running fully local — no ElevenLabs quota. Talk to me.")
    while not stop.is_set():
        wav_path = record_turn(in_idx)
        if not wav_path:
            continue
        text = transcribe(wav_path)
        try:
            os.remove(wav_path)
        except Exception:
            pass
        if not text:
            continue
        log(f"👤 {text}")
        history.append({"role": "user", "content": text})
        try:
            reply = brain(history)
        except Exception as e:
            reply = f"Sorry, I hit an error: {e}"
        log(f"🤖 {reply}")
        history.append({"role": "assistant", "content": reply})
        history = history[:1] + history[-12:]
        speak(reply)
        time.sleep(0.4)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        try:
            with open(STOP_FILE, "w") as f:
                f.write(time.strftime("%Y-%m-%dT%H:%M:%S"))
        except Exception:
            pass
        stop.set()
        print("\n✅ Local live ended (intentional stop).", flush=True)
