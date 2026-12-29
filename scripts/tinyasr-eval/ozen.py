"""itayinbar/Ozen-v1 through transformers (safetensors, no remote code); the same JSON lines as run.c. Usage: ozen.py <wav>..."""
import json, sys, time
import soundfile as sf, torch
from transformers import AutoFeatureExtractor, AutoModelForSpeechSeq2Seq, AutoTokenizer
from transformers.generation.utils import GenerationMixin
torch.set_num_threads(4)
R = dict(pretrained_model_name_or_path="itayinbar/Ozen-v1", revision="82aae03decb5592029922ea15e19ed96d1e8ece3")
M = AutoModelForSpeechSeq2Seq.from_pretrained(**R, use_safetensors=True).eval(); T = AutoTokenizer.from_pretrained(**R); F = AutoFeatureExtractor.from_pretrained(**R)
for p in sys.argv[1:]:
    x, sr = sf.read(p, dtype="float32"); assert len(x) < 30 * sr, p
    t = time.time()
    with torch.inference_mode():
        i = GenerationMixin.generate(M, **F(x, sampling_rate=sr, return_tensors="pt", padding="max_length"), max_new_tokens=220)
    print(json.dumps({"audio": len(x) / sr, "parts": [[{"text": T.decode(i[0], skip_special_tokens=True)}]], "sec": time.time() - t}, ensure_ascii=False), flush=True)
