import sys, soundfile as sf
from kokoro_onnx import Kokoro

text = sys.argv[1] if len(sys.argv) > 1 else "Hello Harlem. This is Nova, speaking with a real neural voice."
voice = sys.argv[2] if len(sys.argv) > 2 else "af_heart"
out = sys.argv[3] if len(sys.argv) > 3 else "/tmp/kokoro-test.wav"

kokoro = Kokoro("/Users/aironthompson/nova/kokoro/kokoro-v1.0.onnx", "/Users/aironthompson/nova/kokoro/voices.bin")
samples, sample_rate = kokoro.create(text, voice=voice, speed=1.0, lang="en-us")
sf.write(out, samples, sample_rate)
print("WROTE", out, len(samples), "samples at", sample_rate)
