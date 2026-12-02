#!/usr/bin/env python3
"""Evaluates candidates for a Hebrew "Fast" speech tier against the Standard model (docs/specs/long-video.md, section 8).

Runs on a CI runner only (Hugging Face is reachable there, not from a cloud session). For each model it runs whisper.cpp
(whisper-cli, language he) on the first N clips of each evaluation set and prints the word error rate per set.

Acceptance rule: a candidate is accepted only if its WER is within 2 points (absolute) of Standard on EVERY set, its licence is
one that allows redistribution, and its ggml conversion was made here from a pinned revision (printed). Otherwise there is no
Hebrew Fast tier.

Usage: hebrew_fast_eval.py <workdir> <n clips per set> <whisper-cli> <model name=path ...>
Prints lines starting with EVAL for the log.
"""
import json, os, re, subprocess, sys, unicodedata

work, n, cli = sys.argv[1], int(sys.argv[2]), sys.argv[3]
models = dict(a.split("=", 1) for a in sys.argv[4:])
SETS = ["ivrit-ai/eval-d1", "ivrit-ai/eval-whatsapp"]
MARGIN = 2.0


def norm(t):
    t = unicodedata.normalize("NFKC", t).lower()
    t = re.sub(r"[֑-ׇ]", "", t)          # niqqud and cantillation
    t = re.sub(r"[^\w\s]", " ", t)                  # punctuation
    return re.sub(r"\s+", " ", t).strip()


def wer(ref, hyp):
    r, h = ref.split(), hyp.split()
    d = list(range(len(h) + 1))
    for i in range(1, len(r) + 1):
        prev, d[0] = d[0], i
        for j in range(1, len(h) + 1):
            cur = d[j]
            d[j] = min(d[j] + 1, d[j - 1] + 1, prev + (r[i - 1] != h[j - 1]))
            prev = cur
    return d[len(h)], len(r)


def clips(name):
    from datasets import load_dataset
    ds = load_dataset(name, split="test", streaming=False) if False else None
    for split in ("test", "train", "validation"):
        try:
            ds = load_dataset(name, split=split)
            break
        except Exception as e:  # noqa
            print("EVAL note", name, split, type(e).__name__, str(e)[:200])
    if ds is None:
        return []
    # The audio is read as bytes and decoded with soundfile (the datasets audio decoder needs torchcodec).
    from datasets import Audio
    if "audio" in ds.column_names:
        ds = ds.cast_column("audio", Audio(decode=False))
    cols = ds.column_names
    print("EVAL set", name, "columns", cols, "rows", len(ds))
    tcol = next((c for c in ("text", "transcript", "transcription", "sentence") if c in cols), None)
    out = []
    import numpy as np, soundfile as sf
    for i, row in enumerate(ds):
        if len(out) >= n:
            break
        a = row.get("audio")
        if a is None or tcol is None:
            continue
        path = os.path.join(work, f"{name.replace('/', '_')}_{i}.wav")
        import io
        arr, sr = sf.read(io.BytesIO(a["bytes"]) if a.get("bytes") else a["path"], dtype="float32")
        if arr.ndim > 1:
            arr = arr.mean(axis=1)
        if sr != 16000:
            import librosa
            arr = librosa.resample(arr, orig_sr=sr, target_sr=16000)
        sf.write(path, arr, 16000, subtype="PCM_16")
        out.append((path, norm(row[tcol])))
    return out


def transcribe(model, wav):
    r = subprocess.run([cli, "-m", model, "-l", "he", "-nt", "-np", "-t", "4", "-f", wav], capture_output=True, text=True, timeout=900)
    return norm(r.stdout)


results = {}
for s in SETS:
    cs = clips(s)
    print("EVAL set", s, "clips", len(cs))
    for name, model in models.items():
        e = w = 0
        for wav, ref in cs:
            a, b = wer(ref, transcribe(model, wav))
            e += a; w += b
        results[(s, name)] = 100.0 * e / max(1, w) if w else None
        print(f"EVAL wer set={s} model={name} wer={results[(s, name)]:.2f} words={w}")

std = "standard"
ok = {}
for name in models:
    if name == std:
        continue
    if any(results.get((s, n)) is None for s in SETS for n in (name, std)):
        # A set that could not be read (the ivrit-ai sets are gated: they need HF_TOKEN) proves nothing: never a pass.
        print(f"EVAL verdict model={name} NOT_EVALUATED (a set had no clips: gated dataset without HF_TOKEN) accepted=False")
        ok[name] = False
        continue
    diffs = [results[(s, name)] - results[(s, std)] for s in SETS]
    ok[name] = all(d <= MARGIN for d in diffs)
    print(f"EVAL verdict model={name} diffs={['%.2f' % d for d in diffs]} within_{MARGIN}_points_on_every_set={ok[name]}")
json.dump({f"{s}|{m}": v for (s, m), v in results.items() if v is not None}, open(os.path.join(work, "results.json"), "w"))
