"""Checks a RetinaFace TFLite model made by retina_to_tflite.sh against the float32 ONNX model it came from, at the
tflite's own input size, on the same inputs: the face scores and box offsets the decode reads. Float16 weights move
them a little; anything beyond the limits below is a broken conversion (exit 1).

With a picture it is shown at several zooms (0.5x, 1x, 3x, 6x around a face), so that faces of every size appear: the
three levels of anchors (strides 8, 16 and 32: small, middle and big faces) must each have at least MIN_PER_LEVEL
anchors over 0.35 in the ONNX model, summed over the views, and the tflite must keep them (a conversion that breaks one
level, e.g. the big faces' head, would pass a check that counts all levels together). Without a picture, a synthetic
input checks the scores only.
Usage: python ml/verify_tflite.py retinaface_mv2.onnx retinaface-mv2-WxH.tflite [picture]
Test hook: VERIFY_BREAK=8|16|32 zeroes that level's scores in the tflite's output (the check must then fail)."""
import math
import os
import re
import sys
import numpy as np
import onnxruntime as ort
from ai_edge_litert.interpreter import Interpreter

MIN_PER_LEVEL = 3      # anchors over 0.35 per level, in the ONNX model, summed over the views
SCORE_LIMIT = 0.025    # largest score difference
LOC_LIMIT = 0.03       # largest box offset difference, on anchors over 0.2
STRIDES = (8, 16, 32)  # RetinaFace's anchor levels, two anchors per cell, in this order
ZOOMS = (0.5, 1.0, 3.0, 6.0)
FACE = (0.5, 0.5)    # where the zoomed views look: a big face of the classroom frame, at its centre (x, y as fractions)
MEAN = np.array([104, 117, 123], np.float32)

onnx_path, tflite_path = sys.argv[1], sys.argv[2]
it = Interpreter(model_path=tflite_path)
it.allocate_tensors()
_, h, w, _ = [int(v) for v in it.get_input_details()[0]['shape']]
named = re.search(r'-(\d+)x(\d+)\.tflite$', tflite_path)
if named and (int(named.group(1)), int(named.group(2))) != (w, h):
    print(f'{tflite_path}: the name says {named.group(1)}x{named.group(2)}, the model takes {w}x{h}')
    sys.exit(1)
sess = ort.InferenceSession(onnx_path, providers=['CPUExecutionProvider'])
rng = np.random.default_rng(7)


def views():
    if len(sys.argv) > 3:
        import cv2
        pic = cv2.imread(sys.argv[3])
        ph, pw = pic.shape[:2]
        # The picture at the model's aspect (a squashed frame would show no faces at the narrow sizes).
        cw, ch = (pw, int(round(pw * h / w))) if pw * h <= ph * w else (int(round(ph * w / h)), ph)
        for z in ZOOMS:
            if z < 1:
                x0, y0 = (pw - cw) // 2, (ph - ch) // 2
                small = cv2.resize(pic[y0:y0 + ch, x0:x0 + cw], (int(w * z), int(h * z)), interpolation=cv2.INTER_AREA).astype(np.float32)
                img = np.empty((h, w, 3), np.float32)
                img[:] = MEAN  # the model's mean: nothing for it to see around the small picture
                oy, ox = (h - small.shape[0]) // 2, (w - small.shape[1]) // 2
                img[oy:oy + small.shape[0], ox:ox + small.shape[1]] = small
            else:
                zw, zh = max(8, int(cw / z)), max(8, int(ch / z))
                x0 = min(max(int(FACE[0] * pw) - zw // 2, 0), pw - zw) if z > 1 else (pw - cw) // 2
                y0 = min(max(int(FACE[1] * ph) - zh // 2, 0), ph - zh) if z > 1 else (ph - ch) // 2
                img = cv2.resize(pic[y0:y0 + zh, x0:x0 + zw], (w, h), interpolation=cv2.INTER_AREA if z == 1 else cv2.INTER_CUBIC).astype(np.float32)
            yield f'{z:g}x', img
    else:
        # Smooth noise with a few bright discs: edges and blobs at every scale (no faces: only the scores are compared).
        base = rng.random((h // 16 + 1, w // 16 + 1, 3)).astype(np.float32)
        img = np.kron(base, np.ones((16, 16, 1), np.float32))[:h, :w] * 255
        yy, xx = np.mgrid[0:h, 0:w]
        for _ in range(12):
            cy, cx, r = rng.integers(0, h), rng.integers(0, w), rng.integers(16, 160)
            img[(yy - cy) ** 2 + (xx - cx) ** 2 < r * r] = rng.random(3) * 255
        yield 'synthetic', img


# Which level each anchor belongs to: the levels follow each other, ceil(h / s) * ceil(w / s) cells of 2 anchors.
level = np.concatenate([np.full(math.ceil(h / s) * math.ceil(w / s) * 2, s) for s in STRIDES])
ref_faces = {s: 0 for s in STRIDES}
flipped = {s: 0 for s in STRIDES}
worst_score = worst_loc = 0.0
for name, img in views():
    x = (img - MEAN)[None]  # NHWC, BGR, as the app feeds it
    ref = dict(zip([o.name for o in sess.get_outputs()], sess.run(None, {sess.get_inputs()[0].name: x.transpose(0, 3, 1, 2).astype(np.float32)})))
    it.set_tensor(it.get_input_details()[0]['index'], x.astype(np.float32))
    it.invoke()
    got = {d['name']: it.get_tensor(d['index']).copy() for d in it.get_output_details()}
    if got['loc'].shape != ref['loc'].shape or got['conf'].shape != ref['conf'].shape or got['conf'].shape[1] != len(level):
        print(f'{tflite_path}: wrong output shape {got["conf"].shape}, the ONNX model gives {ref["conf"].shape}')
        sys.exit(1)
    if os.environ.get('VERIFY_BREAK'):
        got['conf'][0, level == int(os.environ['VERIFY_BREAK']), 1] = 0.0
    rs, gs = ref['conf'][0, :, 1], got['conf'][0, :, 1]
    worst_score = max(worst_score, float(np.abs(gs - rs).max()))
    near = rs >= 0.2  # offsets only count where there is a face to place: the others are noise the decode never reads
    if near.any():
        worst_loc = max(worst_loc, float(np.abs(got['loc'][0] - ref['loc'][0])[near].max()))
    for s in STRIDES:
        m = level == s
        ref_faces[s] += int((rs[m] >= 0.35).sum())
        flipped[s] += int(((rs[m] >= 0.35) ^ (gs[m] >= 0.35)).sum())

print(f'{tflite_path}: {w}x{h}, max score diff {worst_score:.4f}, max offset diff (anchors over 0.2) {worst_loc:.4f}, '
      + ', '.join(f'stride {s}: {ref_faces[s]} faces over 0.35, {flipped[s]} differ' for s in STRIDES))
ok = worst_score < SCORE_LIMIT and worst_loc < LOC_LIMIT and all(flipped[s] <= max(1, ref_faces[s] // 50) for s in STRIDES)
if len(sys.argv) > 3:
    for s in STRIDES:
        if ref_faces[s] < MIN_PER_LEVEL:
            print(f'the pictures give only {ref_faces[s]} anchors over 0.35 at stride {s} in the ONNX model at this size (need {MIN_PER_LEVEL}): not a check of that level')
            ok = False
sys.exit(0 if ok else 1)
