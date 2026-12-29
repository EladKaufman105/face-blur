"""ivrit-ai/zipformer2-66m-streaming-he (int8) through sherpa-onnx; the same JSON lines as run.c. Usage: zip.py <method> <wav>..."""
import json, resource, sys, time
import numpy as np, sherpa_onnx, soundfile as sf
d = "zf/sherpa-onnx/"
r = sherpa_onnx.OnlineRecognizer.from_transducer(tokens=d+"tokens.txt", encoder=d+"encoder.int8.onnx", decoder=d+"decoder.int8.onnx", joiner=d+"joiner.int8.onnx",
    model_type="zipformer2", num_threads=4, decoding_method=sys.argv[1], max_active_paths=4)
for p in sys.argv[2:]:
    a, sr = sf.read(p, dtype="float32"); t0 = time.time(); s = r.create_stream()
    s.accept_waveform(sr, a); s.accept_waveform(sr, np.zeros(int(1.5 * sr), np.float32)); s.input_finished()
    while r.is_ready(s): r.decode_stream(s)
    x = r.get_result_all(s); W = []
    for t, ts in zip(x.tokens, x.timestamps):
        if t[:1] in (" ", "▁") or not W: W.append({"text": "", "start": ts, "end": ts})
        W[-1]["text"] += t.lstrip(" ▁"); W[-1]["end"] = ts
    if p == sys.argv[2]: print("sample", x.text[:80], "||", " ".join(w["text"] for w in W)[:80], file=sys.stderr)
    print(json.dumps({"audio": len(a) / sr, "parts": [W], "sec": time.time() - t0}, ensure_ascii=False), flush=True)
print("peak_mb", resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024, file=sys.stderr)
