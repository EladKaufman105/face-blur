# Temporary: screenshots, export stills and every-frame sheets into the job log (the artifact host is not reachable from the agent).
import base64, glob, io, os, sys
import cv2
from PIL import Image
root = sys.argv[1]

def emit(name, data):
    b = base64.b64encode(data).decode()
    print('@@F ' + name)
    for i in range(0, len(b), 4000):
        print('@@D ' + b[i:i + 4000])

def webp(img, **kw):
    buf = io.BytesIO()
    img.save(buf, 'WEBP', **kw)
    return buf.getvalue()

def rgb(a):
    return Image.fromarray(cv2.cvtColor(a, cv2.COLOR_BGR2RGB))

model = 'app/src/androidTest/assets/models/face_detection_yunet_2023mar.onnx'
for f in sorted(glob.glob(root + '/**/*', recursive=True)):
    if not os.path.isfile(f):
        continue
    name = os.path.relpath(f, root).replace('/', '__')
    if f.endswith('.png'):
        emit(name[:-4] + '.webp', webp(Image.open(f).convert('RGB'), lossless=True, quality=80))
    elif name.endswith(('log.txt', 'instrument.txt', 'logcat.txt')):
        emit(name, open(f, 'rb').read())
    elif f.endswith('.mp4'):
        clip = os.path.basename(f)[7:-4]
        cap = cv2.VideoCapture(f)
        frames = []
        while True:
            ok, a = cap.read()
            if not ok:
                break
            frames.append(a)
        h, w = frames[0].shape[:2]
        for i in (53, 75, 83, 155):
            emit(f'bg-{clip}-{i:03d}.webp', webp(rgb(frames[i]), lossless=True, quality=80))
        det = cv2.FaceDetectorYN.create(model, '', (w, h), 0.5)
        hits = []
        for i, a in enumerate(frames):
            _, found = det.detect(a)
            for d in (found if found is not None else []):
                hits.append((i, *[int(v) for v in d[:4]], round(float(d[-1]), 2)))
        src = cv2.VideoCapture(f'app/src/androidTest/assets/store/{clip}.mp4')
        print('CHECK', clip, 'size', w, h, 'frames', len(frames), 'source', int(src.get(cv2.CAP_PROP_FRAME_COUNT)), 'faces detected in export:', len(hits), hits[:80])
        for t in (0.5, 4.25, 4.5, 7.25, 8.0):
            emit(f'still-{clip}-{int(t * 100):04d}.webp', webp(rgb(frames[min(int(t * 24), len(frames) - 1)]), lossless=True, quality=80))
# r2
# r3
