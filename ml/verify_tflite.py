"""Checks a RetinaFace TFLite model made by retina_to_tflite.sh against the float32 ONNX model it came from, at the
tflite's own input size: the same input (a test picture, else a synthetic one), the same decode inputs (loc, face
score). Float16 weights move the scores a little; anything beyond the limits below is a broken conversion (exit 1).
Usage: python ml/verify_tflite.py retinaface_mv2.onnx retinaface-mv2-WxH.tflite [picture]"""
import sys
import numpy as np
import onnxruntime as ort
from ai_edge_litert.interpreter import Interpreter

MIN_FACES = 8  # anchors over 0.35 the ONNX model must give on the picture
onnx_path, tflite_path = sys.argv[1], sys.argv[2]
it = Interpreter(model_path=tflite_path)
it.allocate_tensors()
_, h, w, _ = [int(v) for v in it.get_input_details()[0]['shape']]
rng = np.random.default_rng(7)
if len(sys.argv) > 3:
    import cv2
    pic = cv2.imread(sys.argv[3])
    # The picture's centre at the model's aspect (a squashed frame would show no faces at the narrow sizes).
    ph, pw = pic.shape[:2]
    cw, ch = (pw, int(round(pw * h / w))) if pw * h <= ph * w else (int(round(ph * w / h)), ph)
    x0, y0 = (pw - cw) // 2, (ph - ch) // 2
    img = cv2.resize(pic[y0:y0 + ch, x0:x0 + cw], (w, h), interpolation=cv2.INTER_AREA).astype(np.float32)
else:
    # Smooth noise with a few bright discs: edges and blobs at every scale (no faces: only the scores are compared; give a picture with faces for the offsets).
    base = rng.random((h // 16 + 1, w // 16 + 1, 3)).astype(np.float32)
    img = np.kron(base, np.ones((16, 16, 1), np.float32))[:h, :w] * 255
    yy, xx = np.mgrid[0:h, 0:w]
    for _ in range(12):
        cy, cx, r = rng.integers(0, h), rng.integers(0, w), rng.integers(16, 160)
        img[(yy - cy) ** 2 + (xx - cx) ** 2 < r * r] = rng.random(3) * 255
mean = np.array([104, 117, 123], np.float32)
x = (img - mean)[None]  # NHWC, BGR, as the app feeds it
sess = ort.InferenceSession(onnx_path, providers=['CPUExecutionProvider'])
ref = dict(zip([o.name for o in sess.get_outputs()], sess.run(None, {sess.get_inputs()[0].name: x.transpose(0, 3, 1, 2).astype(np.float32)})))
it.set_tensor(it.get_input_details()[0]['index'], x.astype(np.float32))
it.invoke()
got = {}
for d in it.get_output_details():
    got[d['name']] = it.get_tensor(d['index'])
# Offsets only count where there is a face to place: the others are noise the decode never reads.
near = ref['conf'][..., 1] >= 0.2
loc_d = np.abs(got['loc'] - ref['loc'])[near].max() if near.any() else 0.0
conf_d = np.abs(got['conf'][..., 1] - ref['conf'][..., 1]).max()
hit = (got['conf'][..., 1] >= 0.35) ^ (ref['conf'][..., 1] >= 0.35)
print(f'{tflite_path}: {w}x{h} anchors {got["loc"].shape[1]} (onnx {ref["loc"].shape[1]}), max |loc| diff (anchors over 0.2) {loc_d:.4f}, max |score| diff {conf_d:.4f}, '
      f'faces over 0.35: {(ref["conf"][..., 1] >= 0.35).sum()} onnx, {(got["conf"][..., 1] >= 0.35).sum()} tflite, {hit.sum()} differ')
ok = got['loc'].shape == ref['loc'].shape and loc_d < 0.05 and conf_d < 0.05 and hit.sum() <= max(2, (ref['conf'][..., 1] >= 0.35).sum() // 50)
# With a picture, there must be faces to compare: a conversion that lowered every score would otherwise pass an empty comparison.
if len(sys.argv) > 3 and (ref['conf'][..., 1] >= 0.35).sum() < MIN_FACES:
    print(f'the picture gives only {(ref["conf"][..., 1] >= 0.35).sum()} anchors over 0.35 in the ONNX model at this size (need {MIN_FACES}): not a check')
    ok = False
sys.exit(0 if ok else 1)
