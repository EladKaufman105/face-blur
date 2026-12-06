// Copies what the web app shares with the Android app (face and people models from the repo's models/ folder, fonts and sound effects from the app's assets) into public/, so there is one source of truth for each.
import { cpSync, existsSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const web = join(dirname(fileURLToPath(import.meta.url)), '..')
const assets = join(web, '..', 'app', 'src', 'main', 'assets')
// The models the Android app downloads at run time (pinned in its model-registry.json), kept outside the APK.
const models = join(web, '..', 'models')
const pub = join(web, 'public')
const copy = (from, to) => {
  mkdirSync(dirname(to), { recursive: true })
  cpSync(from, to, { recursive: true })
}
// The face model in float32 and float16 (see scripts/model_web.py).
const model = join(pub, 'models', 'retinaface_fp16.onnx')
const src = join(models, 'retinaface_mv2.onnx')
if (!existsSync(model) || statSync(model).mtimeMs < statSync(src).mtimeMs || !existsSync(join(pub, 'models', 'retinaface_fp32.onnx'))) {
  execFileSync('python3', [join(web, 'scripts', 'model_web.py'), src, join(pub, 'models')], { stdio: 'inherit' })
}
// YuNet (OpenCV Zoo, 2023mar; float32, 230 KB), the second detector, as the app's own file (one source of truth, nothing fetched from elsewhere at run time).
{
  const yunet = join(models, 'face_detection_yunet_2023mar.onnx')
  const out = join(pub, 'models', 'yunet.onnx')
  if (!existsSync(out) || statSync(out).mtimeMs < statSync(yunet).mtimeMs) copy(yunet, out)
}
// The same YuNet with its input's height and width left open (scripts/yunet_dynamic.py), Fast detection's stream at the frame's full size: weights and nodes untouched, so the same detector as the app's, at any frame size.
{
  const yunet = join(models, 'face_detection_yunet_2023mar.onnx')
  const out = join(pub, 'models', 'yunet_full.onnx')
  const script = join(web, 'scripts', 'yunet_dynamic.py')
  // Made again when the model or the script changes (a hash of both, kept beside the output).
  const stamp = out + '.sha256'
  const hash = createHash('sha256').update(readFileSync(yunet)).update(readFileSync(script)).digest('hex')
  if (!existsSync(out) || !existsSync(stamp) || readFileSync(stamp, 'utf8') !== hash) {
    execFileSync('python3', [script, yunet, out], { stdio: 'inherit' })
    writeFileSync(stamp, hash)
  }
}
// BlazeFace full range (MediaPipe, Apache-2.0), selfie mode's detector, converted from MediaPipe's TFLite model to ONNX (scripts/blazeface_to_onnx.py; float32, 2 MB).
{
  const blaze = join(models, 'blazeface_full_range.onnx')
  const out = join(pub, 'models', 'blazeface_full_range.onnx')
  if (!existsSync(out) || statSync(out).mtimeMs < statSync(blaze).mtimeMs) copy(blaze, out)
}
// Every subtitle font (all under the SIL Open Font License, its text beside them).
for (const f of readdirSync(join(assets, 'fonts'))) if (f.endsWith('.ttf')) copy(join(assets, 'fonts', f), join(pub, 'fonts', f))
copy(join(assets, 'fonts', 'licenses'), join(pub, 'fonts', 'licenses'))
// Allo with its roundness set (the canvas can't set a font's axes; weight stays variable), as the
// app's roundness slider: 0, 25, 75 and 100 (50 is the font's own).
{
  const allo = join(assets, 'fonts', 'allo_hebrew.ttf')
  const outs = [0, 25, 75, 100].map((r) => [r, join(pub, 'fonts', `allo_hebrew_r${r}.ttf`)])
  if (outs.some(([, f]) => !existsSync(f) || statSync(f).mtimeMs < statSync(allo).mtimeMs)) {
    const py = `
import sys
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont
for arg in sys.argv[2:]:
    r, out = arg.split('=', 1)
    instantiateVariableFont(TTFont(sys.argv[1]), {'ROND': int(r)}).save(out)
`
    execFileSync('python3', ['-c', py, allo, ...outs.map(([r, f]) => `${r}=${f}`)], { stdio: 'inherit' })
  }
}
// The speaker model (WeSpeaker ResNet34, CC BY 4.0), as the Android app downloads it (the same pinned
// URL and SHA-256, read from the app's model-registry.json), float32.
const speaker = join(pub, 'models', 'speaker.onnx')
if (!existsSync(speaker)) {
  const src16 = join(pub, 'models', 'speaker16.onnx')
  try {
    const registry = JSON.parse(readFileSync(join(assets, 'model-registry.json'), 'utf8'))
    const entry = registry.packs.flatMap((p) => p.files).find((f) => f.name === 'speaker-wespeaker-r34lm-fp16.onnx')
    if (!entry?.url || !entry?.sha256) throw new Error('model-registry.json has no speaker model with a URL and a SHA-256')
    execFileSync('curl', ['-sSfL', '--retry', '3', '-o', src16, entry.url])
    const sha = createHash('sha256').update(readFileSync(src16)).digest('hex')
    if (sha !== entry.sha256) throw new Error(`the speaker model's SHA-256 is ${sha}, not ${entry.sha256} as in model-registry.json`)
    execFileSync('python3', [join(web, 'scripts', 'model_web.py'), src16, join(pub, 'models'), 'speaker', '--fp32-only'], { stdio: 'inherit' })
    rmSync(src16)
  } catch (e) {
    rmSync(src16, { force: true })
    console.warn('No speaker model (speaker detection will say so):', e.message)
  }
}
// The face-grouping model (SFace, OpenCV Zoo, Apache-2.0): the Zoo's file as the Android app downloads it (the same pinned URL
// and SHA-256, read from the app's model-registry.json), unchanged: float32 is what both run. Fetched by the page only when
// faces are grouped (lib/reid-run.ts); a build without it (no network) just doesn't group.
const sface = join(pub, 'models', 'sface.onnx')
if (!existsSync(sface)) {
  try {
    const registry = JSON.parse(readFileSync(join(assets, 'model-registry.json'), 'utf8'))
    const entry = registry.packs.flatMap((p) => p.files).find((f) => f.name === 'face_recognition_sface_2021dec.onnx')
    if (!entry?.url || !entry?.sha256) throw new Error('model-registry.json has no SFace model with a URL and a SHA-256')
    execFileSync('curl', ['-sSfL', '--retry', '3', '-o', sface, entry.url])
    const sha = createHash('sha256').update(readFileSync(sface)).digest('hex')
    if (sha !== entry.sha256) throw new Error(`the SFace model's SHA-256 is ${sha}, not ${entry.sha256} as in model-registry.json`)
  } catch (e) {
    rmSync(sface, { force: true })
    console.warn('No face-grouping model (faces will not be grouped):', e.message)
  }
}
// The people model (PP-HumanSeg), for background removal: float32 throughout.
const people = join(pub, 'models', 'people.onnx')
const peopleSrc = join(models, 'human_segmentation_pphumanseg_2023mar.onnx')
if (!existsSync(people) || statSync(people).mtimeMs < statSync(peopleSrc).mtimeMs) {
  execFileSync('python3', [join(web, 'scripts', 'model_web.py'), peopleSrc, join(pub, 'models'), 'people', '--fp32-only'], { stdio: 'inherit' })
}
// Sound effects as AAC (every browser decodes it; Safari not Ogg Vorbis everywhere).
mkdirSync(join(pub, 'sfx'), { recursive: true })
for (const f of readdirSync(join(assets, 'sfx'))) {
  if (!f.endsWith('.ogg')) continue
  const out = join(pub, 'sfx', f.replace(/\.ogg$/, '.m4a'))
  if (existsSync(out) && statSync(out).mtimeMs >= statSync(join(assets, 'sfx', f)).mtimeMs) continue
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', join(assets, 'sfx', f), '-c:a', 'aac', '-b:a', '96k', '-movflags', '+faststart', out])
}
copy(join(assets, 'sfx', 'CREDITS.txt'), join(pub, 'sfx', 'CREDITS.txt'))
// Licence texts and the licence data (offline, as the app's): the texts in shared/assets/licences (one copy, also packaged into the
// APK), the libraries' and fonts' list beside them, the model registry (its per-file licence entries are the models' list), and the
// fonts' own OFL files (copied above). The "Open-source licences" screen reads these (src/lib/licences.ts).
copy(join(web, '..', 'shared', 'assets', 'licences'), join(pub, 'licences'))
copy(join(assets, 'model-registry.json'), join(pub, 'licences', 'model-registry.json'))
