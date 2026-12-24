"""The iOS app's face models, as Core ML, from the ONNX models the web app shares (models/):

  ONIT/Models/FaceRetina.mlpackage  RetinaFace (models/retinaface_mv2.onnx), any input size from 32 to 1920 px
                                    per side (each side a multiple of 32), outputs loc / conf / landmarks
  ONIT/Models/FaceYuNet.mlpackage   YuNet (models/face_detection_yunet_2023mar.onnx), 640 x 640, outputs
                                    cls_* / obj_* / bbox_* / kps_*
  ONIT/Models/FaceYuNetFull.mlpackage  the same YuNet with the input's height and width open (any multiple of 32 from
                                    32 to 1920 px per side), for Fast detection's stream at the frame's full size
                                    (web/scripts/yunet_dynamic.py makes the web's yunet_full.onnx the same way)
  ONIT/Models/PeopleSeg.mlpackage   PP-HumanSeg (models/human_segmentation_pphumanseg_2023mar.onnx), 192 x 192, input x
                                    (RGB, (v / 255 - 0.5) / 0.5), output mask (1 x 2 x 192 x 192, the softmax's
                                    probabilities; channel 1 is "person"): the Picture group's people background
  ONIT/Models/FaceBlaze.mlpackage   MediaPipe's BlazeFace full range (models/blazeface_full_range.onnx), 192 x 192,
                                    outputs regressors (1 x 2304 x 16) / scores (1 x 2304 x 1, logits): Selfie detection
  ONIT/Models/FaceSFace.mlpackage   SFace (OpenCV Zoo), input data (1 x 3 x 112 x 112, RGB 0..255, an aligned face),
                                    output fc1 (1 x 128): grouping the faces of one person. Not in models/: the pinned file
                                    of the registry's "identity" pack (the data branch `face-model`)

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
the original models, on several input sizes, on the CPU and with .cpuAndGPU (what the app loads); it fails beyond a
small tolerance. A virtual machine may plan nothing for the GPU: the log says how many operations it planned there.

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
BZ_SRC = os.path.join(ROOT, 'models', 'blazeface_full_range.onnx')
YNF_SIZES = [(640, 640), (736, 1280), (1280, 736), (448, 320), (32, 32)]
BZ_SIZES = [(192, 192)]
PS_SRC = os.path.join(ROOT, 'models', 'human_segmentation_pphumanseg_2023mar.onnx')
PS_SIZES = [(192, 192)]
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


def open_yunet(m):
    """YuNet's graph is shape agnostic (Reshape takes -1, Resize scales by 2): the declared 640 x 640 input and the
    outputs' anchor counts are made symbolic, as web/scripts/yunet_dynamic.py does. Weights and nodes are untouched."""
    (inp,) = m.graph.input
    dims = inp.type.tensor_type.shape.dim
    assert [d.dim_value for d in dims] == [1, 3, 640, 640], 'expected the 640 x 640 YuNet'
    dims[2].ClearField('dim_value'); dims[2].dim_param = 'height'
    dims[3].ClearField('dim_value'); dims[3].dim_param = 'width'
    for o in m.graph.output:
        d = o.type.tensor_type.shape.dim[1]
        d.ClearField('dim_value'); d.dim_param = 'anchors_' + o.name
    del m.graph.value_info[:]
    return m


def prepare(src, tmp, name, rf, sizes=None, dynamic=False):
    m = widen(onnx.load(src))
    p1 = os.path.join(tmp, name + '_fp32.onnx'); onnx.save(m, p1)
    m = fold(m)
    p2 = os.path.join(tmp, name + '_fold.onnx'); onnx.save(m, p2)
    sizes = sizes or (RF_SIZES if rf else [(640, 640)])
    if rf:
        m = upsample_x2(m)
    if dynamic:
        m = open_yunet(m)
    onnx.checker.check_model(m)
    p3 = os.path.join(tmp, name + '_ready.onnx'); onnx.save(m, p3)
    for k, (h, w) in enumerate(sizes):
        x = rand((1, 3, h, w), k)
        if dynamic and (h, w) != (640, 640):
            # The fixed 640 x 640 original can't run other sizes: the open graph is compared with the open graph of the
            # folded model at 640 only (above); here it just has to run and give the anchors of its input.
            names, got = ort_run(p3, x)
            for n, a in zip(names, got):
                stride = int(n.split('_')[-1]) if n.split('_')[-1].isdigit() else 0
                if stride and a.shape[1] != (h // stride) * (w // stride):
                    raise SystemExit(f'{name} {h}x{w}: {n} has {a.shape[1]} anchors')
            continue
        ref = ort_run(p1, x)
        same(ref, ort_run(p2, x), f'{name} folded {h}x{w}')
        same(ref, ort_run(p3, x), f'{name} ready {h}x{w}')
    return p3


def convert(path, name, rf, kind=None):
    kind = kind or ('rf' if rf else 'yn')
    import torch
    import coremltools as ct
    from onnx2torch import convert as to_torch
    model = to_torch(onnx.load(path)).eval()
    shape = {'rf': (1, 3, 544, 960), 'yn': (1, 3, 640, 640), 'ynfull': (1, 3, 640, 640), 'blaze': (1, 3, 192, 192)}[kind]
    x = rand(shape, 7) if kind != 'blaze' else np.random.RandomState(7).uniform(-1, 1, shape).astype(np.float32)
    names, ref = ort_run(path, x)
    with torch.no_grad():
        out = model(torch.from_numpy(x))
    out = out if isinstance(out, (list, tuple)) else [out]
    for n, a, b in zip(names, ref, out):
        d = float(np.abs(a - b.numpy()).max())
        if d > 1e-3:
            raise SystemExit(f'{name}: PyTorch differs from ONNX Runtime on {n} by {d}')
    traced = torch.jit.trace(model, torch.from_numpy(x))
    if kind == 'rf':
        inp = ct.TensorType(name='input', shape=(1, 3, ct.RangeDim(32, 1920, 544), ct.RangeDim(32, 1920, 960)))
    elif kind == 'ynfull':
        inp = ct.TensorType(name='input', shape=(1, 3, ct.RangeDim(32, 1920, 640), ct.RangeDim(32, 1920, 640)))
    else:
        inp = ct.TensorType(name='input', shape=shape)
    ml = ct.convert(traced, inputs=[inp], outputs=[ct.TensorType(name=n) for n in names],
                    convert_to='mlprogram', compute_precision=ct.precision.FLOAT32,
                    minimum_deployment_target=ct.target.iOS17)
    ml.short_description = {'rf': 'RetinaFace MobileNetV2 (yakhyo/retinaface-pytorch, MIT, WIDER FACE)',
                            'yn': 'YuNet 2023mar (OpenCV Zoo, MIT)',
                            'ynfull': 'YuNet 2023mar (OpenCV Zoo, MIT), any input size',
                            'blaze': 'BlazeFace full range (MediaPipe, Apache-2.0)'}[kind]
    dst = os.path.join(OUT, name + '.mlpackage')
    if os.path.exists(dst):
        import shutil
        shutil.rmtree(dst)
    ml.save(dst)
    print('wrote', os.path.relpath(dst, ROOT))
    return dst


def gpu_plan(ml):
    """How many of the model's operations Core ML plans for the GPU (a machine without one plans none)."""
    try:
        import coremltools as ct
        from coremltools.models.compute_device import MLGPUComputeDevice
        from coremltools.models.compute_plan import MLComputePlan
        plan = MLComputePlan.load_from_path(ml.get_compiled_model_path(), compute_units=ct.ComputeUnit.CPU_AND_GPU)
        ops = plan.model_structure.program.functions['main'].block.operations
        used = [u for u in (plan.get_compute_device_usage_for_mlprogram_operation(o) for o in ops) if u is not None]
        on_gpu = sum(isinstance(u.preferred_compute_device, MLGPUComputeDevice) for u in used)
        return f'{on_gpu} of {len(used)} operations planned on the GPU'
    except Exception as e:  # the plan only informs the log; the outputs above are what is checked
        return f'no compute plan ({type(e).__name__}: {e})'


def on_each_unit(mlpackage):
    """The model loaded as the app loads it (Engine/DualModel.swift): .cpuAndGPU in front, .cpuOnly in the background.
    Yields (model, what to call it)."""
    import coremltools as ct
    name = os.path.basename(mlpackage)
    for unit in (ct.ComputeUnit.CPU_ONLY, ct.ComputeUnit.CPU_AND_GPU):
        ml = ct.models.MLModel(mlpackage, compute_units=unit)
        what = f'{name} on {unit.name}'
        if unit == ct.ComputeUnit.CPU_AND_GPU:
            print(f'{name}: {gpu_plan(ml)}')
        yield ml, what


def verify(mlpackage, src, rf, kind=None, sizes=None):
    kind = kind or ('rf' if rf else 'yn')
    fp32 = widen(onnx.load(src))
    if kind == 'ynfull':
        fp32 = open_yunet(fp32)
    tmp = tempfile.mkdtemp()
    p = os.path.join(tmp, 'ref.onnx'); onnx.save(fp32, p)
    sizes = sizes or (RF_SIZES if rf else [(640, 640)])
    for ml, what in on_each_unit(mlpackage):
        worst = 0.0
        for k, (h, w) in enumerate(sizes):
            x = rand((1, 3, h, w), 100 + k) if kind != 'blaze' else np.random.RandomState(100 + k).uniform(-1, 1, (1, 3, h, w)).astype(np.float32)
            names, ref = ort_run(p, x)
            got = ml.predict({'input': x})
            for n, a in zip(names, ref):
                b = np.asarray(got[n]).reshape(a.shape)
                d = float(np.abs(a - b).max())
                worst = max(worst, d)
                # Probabilities (conf, cls, obj) to 1e-3; box regressions to 2e-2 (their units: anchor fractions).
                # BlazeFace: logits to 1e-3, box regressions (input pixels) to 5e-2.
                tol = 1e-3 if n in ('conf', 'scores') or n.startswith(('cls', 'obj')) else (5e-2 if n == 'regressors' else 2e-2)
                if d > tol:
                    raise SystemExit(f'Core ML {what} {h}x{w}: {n} differs from ONNX Runtime by {d}')
        print(f'verified {what} against ONNX Runtime on {len(sizes)} sizes (largest difference {worst:.2e})')


# ---- Picture: PeopleSeg (PP-HumanSeg), the people background's segmentation model ----------------------------------
# Same steps as the face models: float16 weights widened to float32, constants folded, ONNX Runtime checks the
# prepared model against the original, then ONNX -> PyTorch (checked) -> Core ML float32. The model's one input is
# called x and its output "save_infer_model/scale_0.tmp_1"; the Core ML model calls its output "mask".

def ps_run(path, x):
    import onnxruntime as ort
    s = ort.InferenceSession(path, providers=['CPUExecutionProvider'])
    return s.run(None, {s.get_inputs()[0].name: x})


def ps_rand(seed):
    return np.random.RandomState(seed).uniform(-1, 1, (1, 3, 192, 192)).astype(np.float32)


def explicit_pads(m):
    """onnx2torch has no auto_pad: each Conv with SAME_UPPER / SAME_LOWER gets the pads it stands for (from the inferred
    shapes), and ONNX Runtime then checks the result against the original."""
    from onnx import shape_inference
    inferred = shape_inference.infer_shapes(m)
    shapes = {}
    for vi in list(inferred.graph.value_info) + list(inferred.graph.input) + list(inferred.graph.output):
        shapes[vi.name] = [d.dim_value for d in vi.type.tensor_type.shape.dim]
    w_shape = {i.name: list(i.dims) for i in m.graph.initializer}
    n_fixed = 0
    for n in m.graph.node:
        attrs = {a.name: a for a in n.attribute}
        ap = attrs.get('auto_pad')
        if ap is None or ap.s in (b'NOTSET', b''):
            continue
        assert n.op_type == 'Conv', n.op_type
        x = shapes[n.input[0]][2:]
        k = w_shape[n.input[1]][2:]
        strides = list(attrs['strides'].ints) if 'strides' in attrs else [1] * len(k)
        dil = list(attrs['dilations'].ints) if 'dilations' in attrs else [1] * len(k)
        begin, end = [], []
        for i in range(len(k)):
            out = -(-x[i] // strides[i])
            total = max(0, (out - 1) * strides[i] + (k[i] - 1) * dil[i] + 1 - x[i])
            lo = total // 2
            hi = total - lo
            if ap.s == b'SAME_LOWER':
                lo, hi = hi, lo
            begin.append(lo); end.append(hi)
        kept = [a for a in n.attribute if a.name not in ('auto_pad', 'pads')]
        del n.attribute[:]
        n.attribute.extend(kept)
        n.attribute.append(onnx.helper.make_attribute('pads', begin + end))
        n_fixed += 1
    print('PeopleSeg: explicit pads for', n_fixed, 'convolutions')
    return m


def prepare_seg(tmp):
    m = widen(onnx.load(PS_SRC))
    p1 = os.path.join(tmp, 'PeopleSeg_fp32.onnx'); onnx.save(m, p1)
    m = explicit_pads(fold(m))
    onnx.checker.check_model(m)
    p2 = os.path.join(tmp, 'PeopleSeg_ready.onnx'); onnx.save(m, p2)
    for k, (h, w) in enumerate(PS_SIZES):
        x = ps_rand(k)
        d = float(np.abs(ps_run(p1, x)[0] - ps_run(p2, x)[0]).max())
        if d > 0.0:
            raise SystemExit(f'PeopleSeg ready differs from the widened model by {d}')
    return p2


def convert_seg(path):
    import torch
    import coremltools as ct
    from onnx2torch import convert as to_torch
    model = to_torch(onnx.load(path)).eval()
    x = ps_rand(7)
    ref = ps_run(path, x)[0]
    with torch.no_grad():
        out = model(torch.from_numpy(x))
    out = out[0] if isinstance(out, (list, tuple)) else out
    d = float(np.abs(ref - out.numpy()).max())
    if d > 1e-3:
        raise SystemExit(f'PeopleSeg: PyTorch differs from ONNX Runtime by {d}')
    traced = torch.jit.trace(model, torch.from_numpy(x))
    ml = ct.convert(traced, inputs=[ct.TensorType(name='x', shape=(1, 3, 192, 192))],
                    outputs=[ct.TensorType(name='mask')],
                    convert_to='mlprogram', compute_precision=ct.precision.FLOAT32,
                    minimum_deployment_target=ct.target.iOS17)
    ml.short_description = 'PP-HumanSeg 2023mar (PaddleSeg via OpenCV Zoo, Apache-2.0)'
    dst = os.path.join(OUT, 'PeopleSeg.mlpackage')
    if os.path.exists(dst):
        import shutil
        shutil.rmtree(dst)
    ml.save(dst)
    print('wrote', os.path.relpath(dst, ROOT))
    return dst


def verify_seg(mlpackage):
    tmp = tempfile.mkdtemp()
    p = os.path.join(tmp, 'ref.onnx'); onnx.save(widen(onnx.load(PS_SRC)), p)
    for ml, what in on_each_unit(mlpackage):
        worst = 0.0
        for k in range(len(PS_SIZES)):
            x = ps_rand(100 + k)
            ref = ps_run(p, x)[0]
            got = np.asarray(ml.predict({'x': x})['mask']).reshape(ref.shape)
            worst = max(worst, float(np.abs(ref - got).max()))
        # Probabilities, to 1e-3 like the face models' scores.
        if worst > 1e-3:
            raise SystemExit(f'Core ML {what} differs from ONNX Runtime by {worst}')
        print(f'verified {what} against ONNX Runtime (largest difference {worst:.2e})')
# ---- end of Picture's block -----------------------------------------------------------------------------------------

# ---- Subtitles: SpeakerEmbed (WeSpeaker ResNet34-LM), the speaker colours' voice model -----------------------------------
# The model is not in models/: it is a data branch of THIS repository (`speaker-model`), pinned by commit and sha256 in
# app/src/main/assets/model-registry.json (pack "speakers"), which the other platforms download at run time. iOS has no
# download for it: it is converted at BUILD time from that same pinned source, so it is the same network the web and
# Android run. Steps: git fetch of the pinned commit + git show of the file (sha256 checked against the registry) ->
# float16 widened to float32 (widen above) -> constants folded -> ONNX -> PyTorch (checked) -> Core ML float32, input
# feats (1 x 300 x 80: 3 s of log-mel filterbank frames, as the other platforms feed it), output embs (1 x 256).
# When the source cannot be obtained (no network, no origin) the block says so and is SKIPPED: the app is built without
# ONIT/Models/SpeakerEmbed.mlpackage (an optional resource) and the speakers feature says that its model is missing.
# ONIT_SPEAKER_ONNX=/path/to/speaker-wespeaker-r34lm-fp16.onnx uses a local copy (its sha256 is still checked).
SP_REGISTRY = os.path.join(ROOT, 'app', 'src', 'main', 'assets', 'model-registry.json')
SP_PACK = 'speakers'
SP_SHAPE = (1, 300, 80)


def pinned(pack_id):
    """(file name, size, sha256, commit) of a pack's model in the registry."""
    import json
    import re
    with open(SP_REGISTRY, encoding='utf-8') as fh:
        reg = json.load(fh)
    pack = next(p for p in reg['packs'] if p['id'] == pack_id)
    f = pack['files'][0]
    m = re.search(r'/face-blur/([0-9a-f]{40})/', f['url'])
    if not m:
        raise SystemExit(pack_id + ': the registry url has no commit pin: ' + f['url'])
    return f['name'], int(f['size']), f['sha256'], m.group(1)


def sp_fetch(tmp):
    """The pinned ONNX file as a path in tmp, or None (with the reason printed) when it cannot be obtained."""
    import hashlib
    import shutil
    import subprocess
    name, size, sha, commit = pinned(SP_PACK)
    dst = os.path.join(tmp, name)
    local = os.environ.get('ONIT_SPEAKER_ONNX')
    if local:
        if not os.path.isfile(local):
            print('SpeakerEmbed: skipped, ONIT_SPEAKER_ONNX is not a file:', local)
            return None
        shutil.copyfile(local, dst)
    else:
        try:
            # The commit of the `speaker-model` data branch (a checkout in CI has origin; a local clone usually has it).
            subprocess.run(['git', 'fetch', '--depth', '1', '--quiet', 'origin', commit], cwd=ROOT, check=True,
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300)
            blob = subprocess.run(['git', 'show', commit + ':' + name], cwd=ROOT, check=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300).stdout
        except (subprocess.SubprocessError, OSError) as e:
            why = getattr(e, 'stderr', b'') or b''
            print('SpeakerEmbed: skipped, the model could not be fetched from origin (%s %s)' % (type(e).__name__, why.decode('utf-8', 'replace').strip()[:200]))
            return None
        with open(dst, 'wb') as fh:
            fh.write(blob)
    got = hashlib.sha256(open(dst, 'rb').read()).hexdigest()
    if got != sha or os.path.getsize(dst) != size:
        raise SystemExit('SpeakerEmbed: %s does not match the registry (sha256 %s, size %d; expected %s, %d)' % (name, got, os.path.getsize(dst), sha, size))
    print('SpeakerEmbed: source', name, 'sha256 ok (commit', commit[:10] + ')')
    return dst


def sp_rand(seed):
    # Features after the per-bin mean is taken out: roughly zero-centred, a few units wide.
    return np.random.RandomState(seed).normal(0, 2.0, SP_SHAPE).astype(np.float32)


def sp_run(path, x):
    import onnxruntime as ort
    s = ort.InferenceSession(path, providers=['CPUExecutionProvider'])
    return s.run(None, {'feats': x})[0]


def sp_close(a, b, what, tol=2e-3):
    scale = max(1.0, float(np.abs(a).max()))
    d = float(np.abs(a - b.reshape(a.shape)).max())
    if d > tol * scale:
        raise SystemExit(f'{what}: differs by {d} (allowed {tol * scale})')
    return d


def prepare_speaker(src, tmp):
    m = widen(onnx.load(src))
    p1 = os.path.join(tmp, 'SpeakerEmbed_fp32.onnx'); onnx.save(m, p1)
    m = fold(m)
    onnx.checker.check_model(m)
    p2 = os.path.join(tmp, 'SpeakerEmbed_ready.onnx'); onnx.save(m, p2)
    for k in range(2):
        x = sp_rand(k)
        d = float(np.abs(sp_run(p1, x) - sp_run(p2, x)).max())
        if d > 0.0:
            raise SystemExit(f'SpeakerEmbed ready differs from the widened model by {d}')
    return p2


def convert_speaker(path):
    import torch
    import coremltools as ct
    from onnx2torch import convert as to_torch
    model = to_torch(onnx.load(path)).eval()
    x = sp_rand(7)
    ref = sp_run(path, x)
    with torch.no_grad():
        out = model(torch.from_numpy(x))
    out = out[0] if isinstance(out, (list, tuple)) else out
    sp_close(ref, out.numpy(), 'SpeakerEmbed: PyTorch vs ONNX Runtime', 1e-3)
    traced = torch.jit.trace(model, torch.from_numpy(x))
    ml = ct.convert(traced, inputs=[ct.TensorType(name='feats', shape=SP_SHAPE)],
                    outputs=[ct.TensorType(name='embs')],
                    convert_to='mlprogram', compute_precision=ct.precision.FLOAT32,
                    minimum_deployment_target=ct.target.iOS17)
    ml.short_description = 'WeSpeaker ResNet34-LM voice embedding (VoxCeleb, CC-BY-4.0; WeSpeaker authors), 3 s of fbank in, 256 numbers out'
    dst = os.path.join(OUT, 'SpeakerEmbed.mlpackage')
    if os.path.exists(dst):
        import shutil
        shutil.rmtree(dst)
    ml.save(dst)
    print('wrote', os.path.relpath(dst, ROOT))
    return dst


def verify_speaker(mlpackage, ready):
    for ml, what in on_each_unit(mlpackage):
        worst = 0.0
        for k in range(3):
            x = sp_rand(100 + k)
            worst = max(worst, sp_close(sp_run(ready, x), np.asarray(ml.predict({'feats': x})['embs']), f'Core ML {what} vs ONNX Runtime'))
        print(f'verified {what} against ONNX Runtime (largest difference {worst:.2e})')


def speaker_block(tmp, do_verify):
    # A stale package from an earlier run is removed when the source can't be obtained now: never ship a model that was
    # not checked in this run against the pinned file.
    stale = os.path.join(OUT, 'SpeakerEmbed.mlpackage')
    src = sp_fetch(tmp)
    if src is None:
        if os.path.exists(stale):
            import shutil
            shutil.rmtree(stale)
        return
    ready = prepare_speaker(src, tmp)
    pkg = convert_speaker(ready)
    if do_verify:
        verify_speaker(pkg, ready)
# ---- end of Subtitles' block ----------------------------------------------------------------------------------------


# ---- Faces: SFace, grouping the faces of one person ----------------------------------------------------------------------
# Like the speaker model, it is not in models/: the pack "identity" of app/src/main/assets/model-registry.json pins it by
# commit, size and sha256 (data branch `face-model`), and the other platforms download it at run time. iOS converts it at
# BUILD time from that same pinned file. Unlike the speaker model it is REQUIRED: a file that can't be obtained or does
# not match the registry stops the build.
# ONIT_SFACE_ONNX=/path/to/face_recognition_sface_2021dec.onnx uses a local copy (size and sha256 are still checked).
SF_PACK = 'identity'
SF_SHAPE = (1, 3, 112, 112)


def sf_fetch(tmp):
    """The pinned ONNX file as a path in tmp. Any failure stops the script."""
    import hashlib
    import shutil
    import subprocess
    name, size, sha, commit = pinned(SF_PACK)
    dst = os.path.join(tmp, name)
    local = os.environ.get('ONIT_SFACE_ONNX')
    if local:
        shutil.copyfile(local, dst)
    else:
        try:
            subprocess.run(['git', 'fetch', '--depth', '1', '--quiet', 'origin', commit], cwd=ROOT, check=True,
                           stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300)
            blob = subprocess.run(['git', 'show', commit + ':' + name], cwd=ROOT, check=True,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300).stdout
        except (subprocess.SubprocessError, OSError) as e:
            why = getattr(e, 'stderr', b'') or b''
            raise SystemExit('FaceSFace: the model could not be fetched from origin (%s %s)' % (type(e).__name__, why.decode('utf-8', 'replace').strip()[:200]))
        with open(dst, 'wb') as fh:
            fh.write(blob)
    with open(dst, 'rb') as fh:
        got = hashlib.sha256(fh.read()).hexdigest()
    if got != sha or os.path.getsize(dst) != size:
        raise SystemExit('FaceSFace: %s does not match the registry (sha256 %s, size %d; expected %s, %d)' % (name, got, os.path.getsize(dst), sha, size))
    print('FaceSFace: source', name, 'sha256 ok (commit', commit[:10] + ')')
    return dst


def sf_rand(seed):
    # An aligned crop: RGB values 0..255 (the model takes its mean out itself).
    return np.random.RandomState(seed).uniform(0, 255, SF_SHAPE).astype(np.float32)


def sf_run(path, x):
    import onnxruntime as ort
    s = ort.InferenceSession(path, providers=['CPUExecutionProvider'])
    return s.run(['fc1'], {'data': x})[0]


def sf_close(a, b, what):
    """The embeddings are compared by direction (the app normalizes them): cosine, and the values themselves."""
    b = b.reshape(a.shape)
    cos = float((a * b).sum() / (np.linalg.norm(a) * np.linalg.norm(b)))
    d = float(np.abs(a - b).max())
    if cos < 0.99999 or d > 2e-3 * max(1.0, float(np.abs(a).max())):
        raise SystemExit(f'{what}: differs by {d}, cosine {cos}')
    return d


def prepare_sface(src, tmp):
    """Constants folded and float16 widened, as the other models. A BatchNormalization in training mode or a Dropout would not convert
    faithfully: ONNX Runtime checks the prepared model against the original."""
    m = widen(onnx.load(src))
    p1 = os.path.join(tmp, 'FaceSFace_fp32.onnx'); onnx.save(m, p1)
    m = fold(m)
    # The Zoo's file lists its weights among the graph's inputs too (an old exporter): only `data` is an input.
    weights = {i.name for i in m.graph.initializer}
    keep = [i for i in m.graph.input if i.name not in weights]
    del m.graph.input[:]
    m.graph.input.extend(keep)
    onnx.checker.check_model(m)
    p2 = os.path.join(tmp, 'FaceSFace_ready.onnx'); onnx.save(m, p2)
    for k in range(2):
        x = sf_rand(k)
        sf_close(sf_run(src, x), sf_run(p2, x), 'FaceSFace ready vs the original')
    return p2


def convert_sface(path):
    import torch
    import coremltools as ct
    from onnx2torch import convert as to_torch
    model = to_torch(onnx.load(path)).eval()
    x = sf_rand(7)
    ref = sf_run(path, x)
    with torch.no_grad():
        out = model(torch.from_numpy(x))
    out = out[0] if isinstance(out, (list, tuple)) else out
    sf_close(ref, out.numpy(), 'FaceSFace: PyTorch vs ONNX Runtime')
    traced = torch.jit.trace(model, torch.from_numpy(x))
    ml = ct.convert(traced, inputs=[ct.TensorType(name='data', shape=SF_SHAPE)],
                    outputs=[ct.TensorType(name='fc1')],
                    convert_to='mlprogram', compute_precision=ct.precision.FLOAT32,
                    minimum_deployment_target=ct.target.iOS17)
    ml.short_description = 'SFace 2021dec (OpenCV Zoo, Apache-2.0), an aligned 112 px face in, 128 numbers out'
    dst = os.path.join(OUT, 'FaceSFace.mlpackage')
    if os.path.exists(dst):
        import shutil
        shutil.rmtree(dst)
    ml.save(dst)
    print('wrote', os.path.relpath(dst, ROOT))
    return dst


def verify_sface(mlpackage, src):
    for ml, what in on_each_unit(mlpackage):
        worst = 0.0
        for k in range(3):
            x = sf_rand(100 + k)
            worst = max(worst, sf_close(sf_run(src, x), np.asarray(ml.predict({'data': x})['fc1']), f'Core ML {what} vs ONNX Runtime'))
        print(f'verified {what} against ONNX Runtime (largest difference {worst:.2e})')


def sface_block(tmp, do_verify):
    src = sf_fetch(tmp)
    pkg = convert_sface(prepare_sface(src, tmp))
    if do_verify:
        verify_sface(pkg, src)
# ---- end of the SFace block -----------------------------------------------------------------------------------------


def main():
    os.makedirs(OUT, exist_ok=True)
    tmp = tempfile.mkdtemp()
    rf = convert(prepare(RF_SRC, tmp, 'FaceRetina', True), 'FaceRetina', True)
    yn = convert(prepare(YN_SRC, tmp, 'FaceYuNet', False), 'FaceYuNet', False)
    ynf = convert(prepare(YN_SRC, tmp, 'FaceYuNetFull', False, YNF_SIZES, dynamic=True), 'FaceYuNetFull', False, 'ynfull')
    bz = convert(prepare(BZ_SRC, tmp, 'FaceBlaze', False, BZ_SIZES), 'FaceBlaze', False, 'blaze')
    ps = convert_seg(prepare_seg(tmp))
    if '--verify' in sys.argv:
        verify(rf, RF_SRC, True)
        verify(yn, YN_SRC, False)
        verify(ynf, YN_SRC, False, 'ynfull', YNF_SIZES)
        verify(bz, BZ_SRC, False, 'blaze', BZ_SIZES)
        verify_seg(ps)
    sface_block(tmp, '--verify' in sys.argv)
    speaker_block(tmp, '--verify' in sys.argv)


if __name__ == '__main__':
    main()
