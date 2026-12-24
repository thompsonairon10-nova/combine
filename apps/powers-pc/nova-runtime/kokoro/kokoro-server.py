import io, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
import soundfile as sf
from kokoro_onnx import Kokoro

MODEL = "/Users/aironthompson/nova/kokoro/kokoro-v1.0.onnx"
VOICES = "/Users/aironthompson/nova/kokoro/voices.bin"
WAV_OUT = "/tmp/nova-kokoro-out.wav"

print("kokoro-server: loading int8 model...", flush=True)
kokoro = Kokoro(MODEL, VOICES)
print("kokoro-server: model HOT on :17788", flush=True)

class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass
    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        text = self.rfile.read(n).decode("utf-8", "replace").strip()
        voice = self.headers.get("X-Voice", "af_heart")
        if not text:
            self.send_response(400); self.end_headers(); self.wfile.write(b"empty")
            return
        try:
            samples, sr = kokoro.create(text, voice=voice, speed=1.0, lang="en-us")
            buf = io.BytesIO()
            sf.write(buf, samples, sr, format="WAV")
            data = buf.getvalue()
            with open(WAV_OUT, "wb") as f:
                f.write(data)
            self.send_response(200)
            self.send_header("Content-Type", "audio/wav")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        except Exception as e:
            self.send_response(500); self.end_headers()
            self.wfile.write(str(e).encode())

HTTPServer(("127.0.0.1", 17788), H).serve_forever()
