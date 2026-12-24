"""Kokoro chunk prefetch must not delete the file curl is still writing.

speak() synthesizes the next sentence while the current one plays. The
prefetch opens /tmp/nova-kokoro-<pid>-<n+1>.wav immediately. The following
loop iteration used to os.remove() that same path before waiting, so the
write landed on an unlinked inode and every chunk after the first was
treated as a failed synthesis (then the whole line fell back to `say`).
"""
import importlib.util
import os
import socket
import sys
import types
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def load_voice_loop():
    if "sounddevice" not in sys.modules:
        sd = types.ModuleType("sounddevice")
        sd.query_devices = lambda: []
        sd.play = lambda *a, **k: None
        sd.wait = lambda: None
        sd.default = types.SimpleNamespace(device=(None, None))
        sys.modules["sounddevice"] = sd
    spec = importlib.util.spec_from_file_location(
        "local_voice_loop", ROOT / "local-voice-loop.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


class _Proc:
    """curl stand-in: holds the -o file open and finishes the write in wait()."""

    def __init__(self, args, **kwargs):
        self.args = list(args)
        self.out = self.args[self.args.index("-o") + 1]
        self._fh = open(self.out, "wb")
        self._fh.write(b"R" * 40)
        self.returncode = None

    def wait(self, timeout=None):
        self._fh.write(b"W" * 80)
        self._fh.close()
        self.returncode = 0
        return 0

    def kill(self):
        try:
            self._fh.close()
        except Exception:
            pass


class _Sock:
    def settimeout(self, _timeout):
        pass

    def connect_ex(self, _addr):
        return 0

    def close(self):
        pass


class KokoroChunkPrefetch(unittest.TestCase):
    def test_second_chunk_is_played_not_unlinked_mid_write(self):
        lvl = load_voice_loop()
        played = []
        say_calls = []

        def play_wav(path):
            self.assertTrue(os.path.exists(path), path)
            self.assertGreaterEqual(os.path.getsize(path), 100)
            played.append(path)

        def fake_run(args, **kwargs):
            say_calls.append(list(args))
            return types.SimpleNamespace(returncode=0, stdout="", stderr="")

        old_socket = socket.socket
        old_popen = lvl.subprocess.Popen
        old_run = lvl.subprocess.run
        old_sleep = lvl.time.sleep
        old_voice = os.environ.get("NOVA_LOCAL_VOICE")
        old_tts = os.environ.get("NOVA_LOCAL_TTS")
        os.environ["NOVA_LOCAL_VOICE"] = "Heart"
        os.environ.pop("NOVA_LOCAL_TTS", None)
        socket.socket = lambda *a, **k: _Sock()
        lvl.subprocess.Popen = _Proc
        lvl.subprocess.run = fake_run
        lvl.play_wav = play_wav
        lvl.time.sleep = lambda *_a, **_k: None
        # Two sentences that cannot merge under the 200-character chunk cap.
        text = ("A" * 120) + ". " + ("B" * 120) + "."
        try:
            lvl.speak(text)
        finally:
            socket.socket = old_socket
            lvl.subprocess.Popen = old_popen
            lvl.subprocess.run = old_run
            lvl.time.sleep = old_sleep
            if old_voice is None:
                os.environ.pop("NOVA_LOCAL_VOICE", None)
            else:
                os.environ["NOVA_LOCAL_VOICE"] = old_voice
            if old_tts is None:
                os.environ.pop("NOVA_LOCAL_TTS", None)
            else:
                os.environ["NOVA_LOCAL_TTS"] = old_tts
            for i in range(4):
                try:
                    os.remove(f"/tmp/nova-kokoro-{os.getpid()}-{i}.wav")
                except OSError:
                    pass

        self.assertEqual(len(played), 2, played)
        self.assertEqual(say_calls, [])
        self.assertNotEqual(played[0], played[1])


if __name__ == "__main__":
    unittest.main()
