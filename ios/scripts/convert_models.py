"""The iOS app's face models, as Core ML, from the ONNX models the web app shares (models/):

  ONIT/Models/FaceRetina.mlpackage  RetinaFace (models/retinaface_mv2.onnx), any input size from 32 to 1920 px
                                    per side (each side a multiple of 32), outputs loc / conf / landmarks
  ONIT/Models/FaceYuNet.mlpackage   YuNet (models/face_detection_yunet_2023mar.onnx), 640 x 640, outputs
                                    cls_* / obj_* / bbox_* / kps_*

Both float32 throughout, as the web's CPU path (no half precision: the scores must match the web's).
Steps, each checked against ONNX Runtime on the model before it:
  1. float16 weights widened to float32 (as web/scripts/model_web.py --fp32-only);
  2. constants folded into initializers (onnx2torch reads weights from initializers only);
  3. RetinaFace only: its two FPN upsamplings take their output size from another layer's shape (dynamic,
     which Core ML can't convert for flexible input sizes). The app gives it sides that are multiples of 32
     only, where that size is always exactly twice the input: a constant nearest x2 is the same operation
     (checked bit for bit below on several sizes);
  4. ONNX -> PyTorch (onnx2torch), traced, -> Core ML ML Program (coremltools).
With --verify (macOS only: Core ML runs there) the Core ML models' outputs are compared with ONNX Runtime's on
the original models, on several input sizes; it fails beyond a small tolerance.

Run from the repository root: python3 ios/scripts/convert_models.py [--verify]
Needs: ios/scripts/requirements-models.txt
"""
import os
import sys
import tempfile

import numpy as np
import onnx
from onnx import TensorProto, numpy_helper

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT = os.path.join(ROOT, 'ios', 'ONIT', 'Models')
RF_SRC = os.path.join(ROOT, 'models', 'retinaface_mv2.onnx')
YN_SRC = os.path.join(ROOT, 'models', 'face_detection_yunet_2023mar.onnx')
RF_SIZES = [(544, 960), (960, 544), (736, 960), (960, 960), (288, 480), (480, 288), (192, 192), (32, 64)]


def widen(m):
    def w(t):
        if t.data_type == TensorProto.FLOAT16:
            t.CopyFrom(numpy_helper.from_array(numpy_helper.to_array(t).astype(np.float32), t.name))
    for t in m.graph.initializer:
        w(t)
    for n in m.graph.node:
        for a in n.attribute:
            if a.type == onnx.AttributeProto.TENSOR:
                w(a.t)
            if n.op_type == 'Cast' and a.name == 'to' and a.i == TensorProto.FLOAT16:
                a.i = TensorProto.FLOAT
    for vi in list(m.graph.value_info):
        if vi.type.tensor_type.elem_type == TensorProto.FLOAT16:
            vi.type.tensor_type.elem_type = TensorProto.FLOAT
    return m


def fold(m):
    g = m.graph
    inits = {i.name: i for i in g.initializer}
    keep = []
    for n in g.node:
        if n.op_type == 'Identity' and n.input[0] in inits:
            t = onnx.TensorProto(); t.CopyFrom(inits[n.input[0]]); t.name = n.output[0]
            g.initializer.append(t); inits[t.name] = t
        elif n.op_type == 'Constant' and len(n.attribute) == 1 and n.attribute[0].name == 'value':
            t = onnx.TensorProto(); t.CopyFrom(n.attribute[0].t); t.name = n.output[0]
            g.initializer.append(t); inits[t.name] = t
        else:
            keep.append(n)
    del g.node[:]
    g.node.extend(keep)
    return m


def upsample_x2(m):
    g = m.graph
    g.initializer.append(numpy_helper.from_array(np.array([1, 1, 2, 2], np.float32), 'fpn_scale2'))
    g.initializer.append(numpy_helper.from_array(np.zeros((0,), np.float32), 'fpn_roi'))
    n_resize = 0
    for n in g.node:
        if n.op_type == 'Resize':
            attrs = {a.name: onnx.helper.get_attribute_value(a) for a in n.attribute}
            assert attrs.get('mode') == b'nearest', attrs
            x = n.input[0]
            del n.input[:]
            n.input.extend([x, 'fpn_roi', 'fpn_scale2'])
            n_resize += 1
    assert n_resize == 2, n_resize
    need = {o.name for o in g.output}
    keep = []
    for n in reversed(list(g.node)):
        if any(o in need for o in n.output):
            keep.append(n)
            need.update(i for i in n.input if i)
    del g.node[:]
    g.node.extend(reversed(keep))
    used = {i for n in g.node for i in n.input}
    inits = [t for t in g.initializer if t.name in used]
    del g.initializer[:]
    g.initializer.extend(inits)
    return m


def ort_run(path, x):
    import onnxruntime as ort
    s = ort.InferenceSession(path, providers=['CPUExecutionProvider'])
    names = [o.name for o in s.get_outputs()]
    return names, s.run(None, {'input': x})


def same(a, b, what, tol=0.0):
    for (n, p), q in zip(zip(a[0], a[1]), b[1]):
        d = float(np.abs(p - q).max())
        if d > tol:
            raise SystemExit(f'{what}: output {n} differs by {d} (allowed {tol})')


def rand(shape, seed=0):
    return np.random.RandomState(seed).uniform(-123, 152, shape).astype(np.float32)


def prepare(src, tmp, name, rf):
    m = widen(onnx.load(src))
    p1 = os.path.join(tmp, name + '_fp32.onnx'); onnx.save(m, p1)
    m = fold(m)
    p2 = os.path.join(tmp, name + '_fold.onnx'); onnx.save(m, p2)
    sizes = RF_SIZES if rf else [(640, 640)]
    if rf:
        m = upsample_x2(m)
    onnx.checker.check_model(m)
    p3 = os.path.join(tmp, name + '_ready.onnx'); onnx.save(m, p3)
    for k, (h, w) in enumerate(sizes):
        x = rand((1, 3, h, w), k)
        ref = ort_run(p1, x)
        same(ref, ort_run(p2, x), f'{name} folded {h}x{w}')
        same(ref, ort_run(p3, x), f'{name} ready {h}x{w}')
    return p3


def convert(path, name, rf):
    import torch
    import coremltools as ct
    from onnx2torch import convert as to_torch
    model = to_torch(onnx.load(path)).eval()
    shape = (1, 3, 544, 960) if rf else (1, 3, 640, 640)
    x = rand(shape, 7)
    names, ref = ort_run(path, x)
    with torch.no_grad():
        out = model(torch.from_numpy(x))
    out = out if isinstance(out, (list, tuple)) else [out]
    for n, a, b in zip(names, ref, out):
        d = float(np.abs(a - b.numpy()).max())
        if d > 1e-3:
            raise SystemExit(f'{name}: PyTorch differs from ONNX Runtime on {n} by {d}')
    traced = torch.jit.trace(model, torch.from_numpy(x))
    if rf:
        inp = ct.TensorType(name='input', shape=(1, 3, ct.RangeDim(32, 1920, 544), ct.RangeDim(32, 1920, 960)))
    else:
        inp = ct.TensorType(name='input', shape=shape)
    ml = ct.convert(traced, inputs=[inp], outputs=[ct.TensorType(name=n) for n in names],
                    convert_to='mlprogram', compute_precision=ct.precision.FLOAT32,
                    minimum_deployment_target=ct.target.iOS17)
    ml.short_description = ('RetinaFace MobileNetV2 (yakhyo/retinaface-pytorch, MIT, WIDER FACE)' if rf
                            else 'YuNet 2023mar (OpenCV Zoo, MIT)')
    dst = os.path.join(OUT, name + '.mlpackage')
    if os.path.exists(dst):
        import shutil
        shutil.rmtree(dst)
    ml.save(dst)
    print('wrote', os.path.relpath(dst, ROOT))
    return dst


def verify(mlpackage, src, rf):
    import coremltools as ct
    ml = ct.models.MLModel(mlpackage, compute_units=ct.ComputeUnit.CPU_ONLY)
    fp32 = widen(onnx.load(src))
    tmp = tempfile.mkdtemp()
    p = os.path.join(tmp, 'ref.onnx'); onnx.save(fp32, p)
    sizes = RF_SIZES if rf else [(640, 640)]
    worst = 0.0
    for k, (h, w) in enumerate(sizes):
        x = rand((1, 3, h, w), 100 + k)
        names, ref = ort_run(p, x)
        got = ml.predict({'input': x})
        for n, a in zip(names, ref):
            b = np.asarray(got[n]).reshape(a.shape)
            d = float(np.abs(a - b).max())
            worst = max(worst, d)
            # Probabilities (conf, cls, obj) to 1e-3; box regressions to 2e-2 (their units: anchor fractions).
            tol = 1e-3 if n in ('conf',) or n.startswith(('cls', 'obj')) else 2e-2
            if d > tol:
                raise SystemExit(f'Core ML {os.path.basename(mlpackage)} {h}x{w}: {n} differs from ONNX Runtime by {d}')
    print(f'verified {os.path.basename(mlpackage)} against ONNX Runtime on {len(sizes)} sizes (largest difference {worst:.2e})')


def main():
    os.makedirs(OUT, exist_ok=True)
    tmp = tempfile.mkdtemp()
    rf = convert(prepare(RF_SRC, tmp, 'FaceRetina', True), 'FaceRetina', True)
    yn = convert(prepare(YN_SRC, tmp, 'FaceYuNet', False), 'FaceYuNet', False)
    if '--verify' in sys.argv:
        verify(rf, RF_SRC, True)
        verify(yn, YN_SRC, False)


if __name__ == '__main__':
    main()
