#!/usr/bin/env python3
"""One engine on one evaluation set (CI runner only: Hugging Face is not reachable from a cloud session).

Usage: evaluate.py <set> <engine name> <clips> <command...>   the WAV paths are appended to the command.
The command is whisper-cli (JSON files beside the WAVs) or tinyasr's runner (JSON lines).
Prints aggregate and per-clip numbers. Transcripts are printed only for FLEURS (public, CC BY 4.0): the ivrit.ai sets are gated.
"""
import csv, glob, io, json, os, re, resource, subprocess, sys, tarfile, time, unicodedata
import numpy as np, soundfile as sf

setname, engine, n, cmd = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4:]
work = os.path.abspath("clips"); os.makedirs(work, exist_ok=True)

def norm(t):  # scripts/long-video/hebrew_fast_eval.py's rule, plus Arabic and Persian spelling variants
    t = unicodedata.normalize("NFKC", t).lower()
    t = re.sub(r"[\u0591-\u05c7\u064b-\u0652\u0670\u0640\u200e\u200f]", "", t).replace("\u200c", " ")
    t = t.translate(str.maketrans("أإآىيك", "ااایی" + "ک")) if re.search(r"[\u0600-\u06ff]", t) else t
    t = re.sub(r"[^\w\s]", " ", t)
    return re.sub(r"\s+", " ", t).strip()

def edits(r, h):  # (substitutions, deletions, insertions)
    d = np.zeros((len(r) + 1, len(h) + 1), np.int32); d[:, 0] = range(len(r) + 1); d[0] = range(len(h) + 1)
    for i in range(1, len(r) + 1):
        for j in range(1, len(h) + 1):
            d[i, j] = min(d[i-1, j] + 1, d[i, j-1] + 1, d[i-1, j-1] + (r[i-1] != h[j-1]))
    i, j, s, de, ins = len(r), len(h), 0, 0, 0
    while i or j:
        if i and j and d[i, j] == d[i-1, j-1] + (r[i-1] != h[j-1]): s += r[i-1] != h[j-1]; i -= 1; j -= 1
        elif i and d[i, j] == d[i-1, j] + 1: de += 1; i -= 1
        else: ins += 1; j -= 1
    return s, de, ins

def save(data, i):
    a, sr = sf.read(io.BytesIO(data), dtype="float32")
    if a.ndim > 1: a = a.mean(axis=1)
    if sr != 16000:
        import librosa
        a = librosa.resample(a, orig_sr=sr, target_sr=16000)
    p = f"{work}/{i:04d}.wav"; sf.write(p, a, 16000, subtype="PCM_16"); return p, len(a) / 16000

items = []
if setname.startswith("fleurs/"):
    from huggingface_hub import hf_hub_download
    loc = setname.split("/")[1]
    get = lambda f: hf_hub_download("google/fleurs", f"data/{loc}/{f}", repo_type="dataset")
    rows, seen = {}, set()
    for r in csv.reader(open(get("test.tsv"), encoding="utf-8"), delimiter="\t", quoting=csv.QUOTE_NONE):
        if r[0] not in seen and len(rows) < n: seen.add(r[0]); rows[r[1]] = r[2]   # one recording per sentence
    with tarfile.open(get("audio/test.tar.gz")) as t:
        for m in t:
            b = os.path.basename(m.name)
            if b in rows: items.append((b, rows[b], *save(t.extractfile(m).read(), len(items))))
else:
    from datasets import load_dataset, Audio
    ds = load_dataset(setname, split="test").cast_column("audio", Audio(decode=False))
    for i, r in enumerate(ds):
        if i >= n: break
        a = r["audio"]; items.append((str(i), r["text"], *save(a.get("bytes") or open(a["path"], "rb").read(), i)))

paths = [x[2] for x in items]; audio = sum(x[3] for x in items)
print(f"EVAL start set={setname} engine={engine} clips={len(items)} audio_sec={audio:.0f}", flush=True)
t0 = time.time(); r = subprocess.run(cmd + paths, capture_output=True, text=True); wall = time.time() - t0
print("EVAL stderr", r.stderr[-300:].replace("\n", " / ") if setname.startswith("fleurs") or r.returncode else r.stderr[-15:].strip())
if r.returncode: print("EVAL FAILED", r.returncode, r.stderr[-1500:]); sys.exit(1)
rss = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss / 1024
if glob.glob(work + "/*.wav.json"):
    hyps = [" ".join(s["text"].strip() for s in json.load(open(p + ".json", errors="replace"))["transcription"]) for p in paths]
else:
    hyps = [" ".join(w["text"].strip() for part in json.loads(l)["parts"] for w in part) for l in r.stdout.splitlines()]
assert len(hyps) == len(items)
S = D = I = W = ce = cl = 0; per = []
for (name, ref, _, sec), hyp in zip(items, hyps):
    a, b = norm(ref).split(), norm(hyp).split(); s, d, i = edits(a, b)
    S += s; D += d; I += i; W += len(a); per.append([s + d + i, len(a)])
    if setname.startswith("fleurs/"):
        ra, hb = list(" ".join(a)), list(" ".join(b)); ce += sum(edits(ra, hb)); cl += len(ra)
        print("EVAL text", json.dumps({"id": name, "engine": engine, "ref": ref, "hyp": hyp, "err": s + d + i, "words": len(a)}, ensure_ascii=False))
print("EVAL result", json.dumps({"set": setname, "engine": engine, "clips": len(items), "words": W, "wer": round(100 * (S + D + I) / W, 2), "sub": S, "del": D, "ins": I,
      "cer": round(100 * ce / cl, 2) if cl else None, "audio_sec": round(audio), "wall_sec": round(wall, 1), "x_realtime": round(audio / wall, 2), "peak_mb": round(rss), "per_clip": per}))
