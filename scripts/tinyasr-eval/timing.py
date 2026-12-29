"""Word times of tinyasr against whisper.cpp's DTW times (what ONIT bleeps by), on the words both heard, FLEURS Hebrew."""
import difflib, json, subprocess, sys, glob, re
import numpy as np
clean = lambda t: re.sub(r"[^\w]", "", t)
paths = sorted(glob.glob("clips/*.wav"))
r = subprocess.run(["ta/run", "ta/m.tzf", "ta/vad.onnx", "he", "4"] + paths, capture_output=True, text=True, check=True)
ds, dur, gap = [], [], []
for p, l in zip(paths, r.stdout.splitlines()):
    T = [(clean(w["text"]), w["start"], w["end"]) for part in json.loads(l)["parts"] for w in part]
    W = []
    for s in json.load(open(p + ".json", errors="replace"))["transcription"]:
        for t in s["tokens"]:
            if t["text"].startswith("[_") or t.get("t_dtw", -1) < 0: continue
            if t["text"].startswith(" ") or not W: W.append(["", t["t_dtw"] / 100])
            W[-1][0] += t["text"]
    W = [(clean(a), b) for a, b in W]
    dur += [e - s for _, s, e in T]
    m = difflib.SequenceMatcher(None, [a[0] for a in T], [b[0] for b in W], autojunk=False)
    for a, b, k in m.get_matching_blocks():
        ds += [T[a + i][1] - W[b + i][1] for i in range(k)]
ds, dur = np.array(ds), np.array(dur); c = ds - np.median(ds)
print("EVAL timing", json.dumps({"matched": len(ds), "median_diff": round(float(np.median(ds)), 3), "abs_dev_p50_p90_p99": [round(float(x), 3) for x in np.percentile(abs(c), [50, 90, 99])],
  "over_200ms": round(float((abs(c) > .2).mean()), 3), "word_dur_p10_p50_p90": [round(float(x), 3) for x in np.percentile(dur, [10, 50, 90])], "under_60ms": round(float((dur < .06).mean()), 3)}))
