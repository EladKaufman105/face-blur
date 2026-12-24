#!/usr/bin/env python3
"""Makes cluster.json and align.json (the shared test vectors of face re-identification) with an
implementation of the rules written independently of lib/reid.ts and FaceReid.kt (numpy, SVD-free).
Run: python3 shared/vectors/reid/gen-reid.py   (writes next to itself). The expected groups are this
script's; web tests/reid.cjs and the app's FaceReidTest must agree with them."""
import json, pathlib, itertools
import numpy as np

HERE = pathlib.Path(__file__).parent
MERGE, LINK, MINS = 0.60, 0.50, 2

def unit(v):
    v = np.array(v, dtype=np.float64)
    return v / np.linalg.norm(v)

def track_emb(samples):
    if len(samples) < MINS:
        return None
    m = np.sum([unit(s) for s in samples], axis=0)
    n = np.linalg.norm(m)
    return None if n < 1e-9 else m / n

def groups(items):
    base = [t for t in items if not t.get("piece")]
    out = cluster(base)
    if len(base) == len(items):
        return out
    key = lambda t: (t["first"], t["id"])
    by = {t["id"]: t for t in items}
    emb = {t["id"]: track_emb(t["samples"]) for t in items}
    clash = lambda i, j: not (by[i]["last"] < by[j]["first"] or by[j]["last"] < by[i]["first"])
    grouped = {i for g in out for i in g}
    sets = out + [[t["id"]] for t in base if t["id"] not in grouped and emb[t["id"]] is not None]
    sets = sorted([(list(s), list(s)) for s in sets], key=lambda s: key(by[s[0][0]]))  # (compared with, all)
    left = []
    for p in sorted([t for t in items if t.get("piece")], key=key):
        e, best = emb[p["id"]], None
        for known, ids in (sets if e is not None else []):
            if any(clash(p["id"], i) for i in ids):
                continue
            c = [e @ emb[i] for i in known]
            avg = sum(c) / len(c)
            if min(c) >= LINK and avg >= MERGE and (best is None or avg > best[0]):
                best = (avg, ids)
        if best:
            best[1].append(p["id"])
        else:
            left.append(p)
    return sorted([ids for _, ids in sets if len(ids) > 1] + cluster(left), key=lambda g: g[0])

def cluster(items):
    items = sorted(items, key=lambda t: (t["first"], t["id"]))
    emb = [track_emb(t["samples"]) for t in items]
    ids = [i for i, e in enumerate(emb) if e is not None]
    def clash(i, j):
        return not (items[i]["last"] < items[j]["first"] or items[j]["last"] < items[i]["first"])
    cl = [[i] for i in ids]
    while True:
        best = None
        for x, y in itertools.combinations(range(len(cl)), 2):
            pairs = [(p, q) for p in cl[x] for q in cl[y]]
            if any(clash(p, q) or emb[p] @ emb[q] < LINK for p, q in pairs):
                continue
            avg = sum(emb[p] @ emb[q] for p, q in pairs) / len(pairs)
            if avg >= MERGE and (best is None or avg > best[0]):
                best = (avg, x, y)
        if best is None:
            break
        _, x, y = best
        cl[x] = sorted(cl[x] + cl[y])
        del cl[y]
    return sorted([[items[i]["id"] for i in c] for c in cl if len(c) > 1], key=lambda g: g[0])

def vec(*c):  # a 4-d direction
    return [float(x) for x in c]

# Directions at known angles in 4-d: cos(a, b) = a . b for unit vectors.
A = vec(1, 0, 0, 0)
def at(cos, axis=1):  # a unit vector whose cosine with A is `cos`
    v = [cos, 0, 0, 0]; v[axis] = float(np.sqrt(1 - cos * cos)); return v

cases = []
def case(name, why, items):
    cases.append({"name": name, "why": why, "items": items, "groups": groups(items)})

T = lambda id, first, last, *samples: {"id": id, "first": first, "last": last, "samples": [list(s) for s in samples]}
P = lambda *a: {**T(*a), "piece": True}  # a short piece the extra coverage added

case("same face, a gap", "Two tracks of one direction that never share a frame join.", [T(0, 0, 50, A, A), T(1, 60, 90, A, A)])
case("together on screen", "Identical faces on the same frames are two people: never joined.", [T(0, 0, 50, A, A), T(1, 40, 90, A, A)])
case("touching ranges", "A track ending on the frame the other starts shares that frame: not joined.", [T(0, 0, 50, A, A), T(1, 50, 90, A, A)])
case("next frame", "The next frame is free: joined.", [T(0, 0, 50, A, A), T(1, 51, 90, A, A)])
case("different people", "Cosine 0.30 is far under the line.", [T(0, 0, 50, A, A), T(1, 60, 90, at(0.30), at(0.30))])
case("just under the line", "Cosine 0.59 stays apart; 0.61 joins (margins of 0.01 keep rounding out of it).", [T(0, 0, 50, A, A), T(1, 60, 90, at(0.59), at(0.59)), T(2, 100, 120, at(0.20, 2), at(0.20, 2))])
case("just over the line", "Cosine 0.61 joins.", [T(0, 0, 50, A, A), T(1, 60, 90, at(0.61), at(0.61))])
case("one crop is a guess", "A track with a single crop is never grouped, even if it matches exactly.", [T(0, 0, 50, A, A), T(1, 60, 90, A)])
case("no crops", "A track with no crops stays alone.", [T(0, 0, 50, A, A), T(1, 60, 90), T(2, 100, 120, A, A)])
# a chain: B is between A and C, but A and C are far apart
B = unit([0.65, 0.55, 0, 0]).tolist()
a_ = unit([1, 0, 0, 0]).tolist()
c_ = unit([0.0, 1, 0, 0]).tolist()
case("no chain", "A~B (0.76) and B~C (0.65) but A~C is 0: after A and B join, C is not added (every pair must reach 0.50).", [T(0, 0, 10, a_, a_), T(1, 20, 30, B, B), T(2, 40, 50, c_, c_)])
case("three of one person", "Three shots of one person, with a stranger on screen with the middle one, become one group of three.", [T(0, 0, 40, A, A), T(1, 50, 90, at(0.9), at(0.9)), T(2, 100, 140, at(0.85), at(0.85)), T(3, 55, 85, vec(0, 0, 1, 0), vec(0, 0, 1, 0))])
case("two people, two groups", "Two people each seen twice: two groups, never crossed.", [T(0, 0, 40, A, A), T(1, 0, 40, vec(0, 1, 0, 0), vec(0, 1, 0, 0)), T(2, 60, 100, A, A), T(3, 60, 100, vec(0, 1, 0, 0), vec(0, 1, 0, 0))])
case("join blocked by a third", "1 and 2 share frames, so they are two people even though both match 0: the closer one (1) joins 0, 2 stays out.", [T(0, 0, 40, A, A), T(1, 50, 90, A, A), T(2, 60, 100, at(0.95), at(0.95))])
case("samples are averaged", "One odd crop (a blur) does not stop a match: the mean of the track's crops decides.", [T(0, 0, 40, A, A, A), T(1, 50, 90, A, A, at(0.0))])
case("unnormalized samples", "Only the direction counts, not the length.", [T(0, 0, 40, [5, 0, 0, 0], [3, 0, 0, 0]), T(1, 50, 90, [0.1, 0, 0, 0], [0.2, 0, 0, 0])])
case("order of ids", "Ids need not be in time order; groups list tracks by start.", [T(7, 60, 90, A, A), T(3, 0, 50, A, A), T(5, 100, 120, A, A)])
case("a piece joins its person", "A short piece is put with the group it matches; one on screen with that group, and a stranger, stay out.", [T(0, 0, 40, A, A), T(1, 60, 90, A, A), P(2, 100, 104, at(0.9), at(0.9)), P(3, 30, 34, A, A), P(4, 110, 114, at(0.3), at(0.3))])
case("a piece never joins two people", "1 and 2 (cosine 0.55) stay two; the piece between them, that would raise their average, joins only the one it is most like.", [T(1, 0, 40, A, A), T(2, 50, 90, at(0.55), at(0.55)), P(3, 100, 104, at(0.9), at(0.9))])
case("pieces among themselves", "Two pieces of a face no longer track has are one person; a piece with one crop stays alone.", [T(0, 0, 40, A, A), P(1, 50, 54, vec(0, 1, 0, 0), vec(0, 1, 0, 0)), P(2, 60, 64, vec(0, 1, 0, 0), vec(0, 1, 0, 0)), P(3, 70, 74, A)])

json.dump({"about": "Face re-identification: tracks (id, first and last frame, the embeddings of their crops) and the groups of ids that are one person (shared/detect/reid.json: REID_MERGE 0.60, REID_LINK 0.50, REID_MIN_SAMPLES 2). Made by gen-reid.py; read by web tests/reid.cjs and the app's FaceReidTest.", "merge": MERGE, "link": LINK, "minSamples": MINS, "cases": cases}, open(HERE / "cluster.json", "w"), indent=1)

# Alignment: five landmarks -> the similarity transform onto SFace's template (least squares by numpy).
TPL = np.array([[38.2946, 51.6963], [73.5318, 51.5014], [56.0252, 71.7366], [41.5493, 92.3655], [70.7299, 92.2041]])
def similarity(k):
    k = np.array(k, dtype=np.float64).reshape(5, 2)
    ms, md = k.mean(0), TPL.mean(0)
    s, d = k - ms, TPL - md
    # x' = a x - b y + tx ; y' = b x + a y + ty, solved as a linear least squares in (a, b)
    A_ = np.concatenate([np.stack([s[:, 0], -s[:, 1]], 1), np.stack([s[:, 1], s[:, 0]], 1)])
    y = np.concatenate([d[:, 0], d[:, 1]])
    (a, b), *_ = np.linalg.lstsq(A_, y, rcond=None)
    tx = md[0] - (a * ms[0] - b * ms[1]); ty = md[1] - (b * ms[0] + a * ms[1])
    return [float(a), float(b), float(-b), float(a), float(tx), float(ty)]
faces = [
    [112 + 0, 150, 160, 148, 136, 175, 118, 200, 154, 199],
    [400, 300, 470, 310, 430, 350, 402, 380, 462, 388],
    [50, 60, 90, 56, 71, 80, 55, 100, 86, 97],
    [38.2946, 51.6963, 73.5318, 51.5014, 56.0252, 71.7366, 41.5493, 92.3655, 70.7299, 92.2041],
]
json.dump({"about": "Alignment: five landmarks (x y x y ...) and the canvas transform [a, b, c, d, e, f] (x' = a x + c y + e, y' = b x + d y + f) onto SFace's template, by least squares; yaw is the nose's offset from the eyes' middle in eye distances.",
           "cases": [{"kps": f, "m": similarity(f), "yaw": float(abs(f[4] - (f[0] + f[2]) / 2) / np.hypot(f[2] - f[0], f[3] - f[1]))} for f in faces]},
          open(HERE / "align.json", "w"), indent=1)
print(json.dumps([(c["name"], c["groups"]) for c in cases], indent=0))
