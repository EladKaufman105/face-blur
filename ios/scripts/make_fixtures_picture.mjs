// Writes the Picture group's iOS test fixtures from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/picture_cases.json
//     camera.ts      cropFraction, reframePath (seeded random faces, cuts), viewRect
//     exportopts.ts  outputSize with the frame format
//     seg.ts         PeopleFinder.tileWeights and .people (the tiling, with a deterministic stand-in for the model),
//                    MaskSmoother (a seeded sequence of masks with a cut)
//     watermark.ts   drawWatermark's layout (a recording canvas stands in for the browser's)
//     substyle.ts    fontWeight
//     safezone.ts    zoneOf, appliesTo
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_picture.mjs
// (Node 22.18+ needs no flag.) Rerun after changing web/src/lib/camera.ts, seg.ts, watermark.ts or safezone.ts.
import { writeFileSync, mkdirSync, readFileSync, mkdtempSync } from 'node:fs'
import os from 'node:os'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
// The web's imports without an extension, and ONNX Runtime (not installed here: seg.ts only needs the name).
const STUB = 'data:text/javascript,export const env={wasm:{}};export const InferenceSession={};export class Tensor{};export default {}'
if (mod.registerHooks) {
  mod.registerHooks({
    resolve(s, c, next) {
      if (s.startsWith('onnxruntime-web')) return { url: STUB, shortCircuit: true }
      try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e }
    },
  })
}
globalThis.__CHANNEL__ = 'release'
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const CAM = await lib('camera.ts')
const EXP = await lib('exportopts.ts')
// seg.ts uses constructor parameter properties, which Node's strip-only mode refuses: it is transformed into a temporary file.
const tmp = mkdtempSync(path.join(os.tmpdir(), 'picture-fixtures-'))
const js = mod.stripTypeScriptTypes(readFileSync(path.join(root, 'web/src/lib/seg.ts'), 'utf8'), { mode: 'transform' })
writeFileSync(path.join(tmp, 'seg.mjs'), js)
const SEG = await import(pathToFileURL(path.join(tmp, 'seg.mjs')).href)
const WM = await lib('watermark.ts')
const SUB = await lib('substyle.ts')
const SAFE = await lib('safezone.ts')

const f32 = Math.fround
function rng(seed) {
  let a = seed >>> 0
  return () => {
    a = (a + 0x6d2b79f5) >>> 0
    let t = a
    t = Math.imul(t ^ (t >>> 15), t | 1)
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61)
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}
const rnd = rng(20261222)
const between = (a, b) => a + (b - a) * rnd()
const r6 = (v) => Math.round(v * 1e6) / 1e6
const arr = (a) => Array.from(a, (v) => (Number.isNaN(v) ? null : v))

const result = {}

// --- camera.ts
result.crop = []
for (const [w, h] of [[1920, 1080], [1080, 1920], [1080, 1080], [3840, 2160], [720, 1280], [1000, 1250], [0, 10]]) {
  for (const ratio of [0, 9 / 16, 1, 4 / 5]) result.crop.push({ w, h, ratio, expected: CAM.cropFraction(w, h, ratio) })
}
result.outputSize = []
for (const [w, h] of [[1920, 1080], [1080, 1920], [1079, 1919], [3840, 2160], [640, 360], [1000, 1250], [3, 3]]) {
  for (const aspect of ['original', '9:16', '1:1', '4:5']) result.outputSize.push({ w, h, aspect, expected: EXP.outputSize(w, h, 0, aspect) })
}
result.view = []
for (let k = 0; k < 40; k++) {
  const w = Math.round(between(400, 2000)), h = Math.round(between(400, 2000))
  const crop = CAM.cropFraction(w, h, [9 / 16, 1, 4 / 5][k % 3])
  const center = [between(0.1, 0.9), between(0.1, 0.9)]
  const sx = k % 2 ? between(-0.03, 0.03) : 0, sy = k % 2 ? between(-0.03, 0.03) : 0, zoom = k % 2 ? 1 + between(0, 0.2) : 1
  result.view.push({ w, h, crop, center, sx, sy, zoom, expected: CAM.viewRect(w, h, crop, center, sx, sy, zoom) })
}
// Faces: a few tracks of random walks, boxes as float32 (the model's own type).
function makeTrack(id, first, count) {
  const boxes = []
  let cx = between(0.15, 0.85), cy = between(0.2, 0.7)
  const w = between(0.05, 0.3), h = w * between(1, 1.4)
  for (let i = 0; i < count; i++) {
    cx = Math.min(0.95, Math.max(0.05, cx + between(-0.012, 0.012)))
    cy = Math.min(0.95, Math.max(0.05, cy + between(-0.008, 0.008)))
    boxes.push(f32(cx), f32(cy), f32(w * between(0.95, 1.05)), f32(h * between(0.95, 1.05)))
  }
  return { id, first, best: first, boxes }
}
result.reframe = []
for (let k = 0; k < 16; k++) {
  const n = Math.round(between(30, 90))
  const fps = [24, 25, 30, 60][k % 4]
  const tracks = []
  const count = k % 6 === 0 ? 0 : 1 + (k % 4)
  for (let t = 0; t < count; t++) {
    const first = Math.floor(between(0, n * 0.6))
    tracks.push(makeTrack(t + 1, first, Math.max(1, Math.floor(between(5, n - first)))))
  }
  const cuts = k % 3 === 0 ? [Math.floor(n * 0.4), Math.floor(n * 0.7), 0, n + 3] : []
  const [cw, ch] = [[0.3164, 1], [1, 0.5625], [0.5625, 1], [1, 1], [0.8, 1]][k % 5]
  const p = CAM.reframePath(n, tracks, cuts, fps, cw, ch)
  result.reframe.push({ n, fps, cuts, cropW: cw, cropH: ch, tracks, x: arr(p.x), y: arr(p.y) })
}

// --- seg.ts
const pf = Object.create(SEG.PeopleFinder.prototype)
pf.weights = new Map()
result.tileWeights = []
for (const [side, tiles] of [[36, 3], [64, 3], [8, 3], [25, 2], [37, 3]]) result.tileWeights.push({ side, tiles, expected: Array.from(pf.tileWeights(side, tiles), arr) })
// A stand-in for the model: a smooth, position dependent probability map from the square's place and size.
pf.infer = async function (src, x, y, side) {
  const p = new Float32Array(192 * 192)
  for (let j = 0; j < 192; j++) for (let i = 0; i < 192; i++) {
    const u = (x + (i + 0.5) / 192 * side) / src.w, v = (y + (j + 0.5) / 192 * side) / src.h
    p[j * 192 + i] = 0.5 + 0.5 * Math.sin(7 * u + 3 * v) * Math.cos(5 * v - 2 * u)
  }
  return p
}
result.people = []
for (const [w, h, mw, mh] of [[576, 324, 64, 36], [324, 576, 36, 64], [400, 400, 32, 32], [500, 400, 40, 32], [576, 240, 64, 27], [300, 600, 25, 50]]) {
  const got = await pf.people({ w, h }, w, h, mw, mh)
  result.people.push({ w, h, mw, mh, expected: arr(Array.from(got, (v) => r6(v))) })
}
// The tile's offsets are all the stand-in sees: also the places it was asked for.
const asked = []
const base = pf.infer
pf.infer = async function (src, x, y, side) { asked.push([x, y, side]); return base.call(this, src, x, y, side) }
result.tilePlaces = []
for (const [w, h] of [[576, 324], [324, 576], [400, 400], [500, 400], [1000, 300]]) {
  asked.length = 0
  await pf.people({ w, h }, w, h, 32, 18)
  result.tilePlaces.push({ w, h, places: asked.map((a) => a.slice()) })
}
// The smoother: masks and gray frames from a seeded generator, a new shot in the middle.
result.smoother = []
for (const n of [16, 40]) {
  const outMasks = []
  const sm = new SEG.MaskSmoother(n, (index, m) => outMasks.push({ index, mask: Array.from(m) }))
  const frames = []
  for (let f = 0; f < 14; f++) {
    const mask = new Float32Array(n), gray = new Float32Array(n)
    for (let i = 0; i < n; i++) { mask[i] = f32(rnd()); gray[i] = f32(f < 7 ? 100 + (i % 5) + (f % 2) * 2 : 30 + (f === 9 ? 40 * (i % 3) : 0)) }
    const shot = f === 7
    sm.add(f, mask, gray, shot)
    frames.push({ index: f, mask: Array.from(mask), gray: Array.from(gray), newShot: shot })
  }
  sm.flush()
  result.smoother.push({ n, frames, expected: outMasks })
}

// --- watermark.ts: a canvas that records what is drawn. Text is measured as 0.55 of its size per character; ascent 0.8, descent 0.25.
function recorder() {
  const calls = []
  const ctx = {
    calls,
    font: '', textBaseline: '', direction: 'ltr', textAlign: 'left', globalAlpha: 1, shadowColor: '', shadowBlur: 0, shadowOffsetY: 0, lineJoin: '', lineWidth: 0, strokeStyle: '', fillStyle: '',
    save() {}, restore() {}, beginPath() {}, fill() {},
    measureText(s) { const size = parseFloat(this.font.split(' ')[1]); return { width: s.length * size * 0.55, fontBoundingBoxAscent: size * 0.8, fontBoundingBoxDescent: size * 0.25 } },
    drawImage(img, x, y, w, h) { calls.push({ op: 'image', x, y, w, h, alpha: this.globalAlpha }) },
    strokeText(t, x, y) { calls.push({ op: 'stroke', x, y, align: this.textAlign }) },
    fillText(t, x, y) { calls.push({ op: 'text', x, y, align: this.textAlign, alpha: this.globalAlpha, fill: this.fillStyle }) },
    roundRect(x, y, w, h, r) { calls.push({ op: 'box', x, y, w, h, r }) },
  }
  return ctx
}
result.watermark = []
const looks = ['plain', 'shadow', 'outline', 'box']
let k = 0
for (const [width, height] of [[1920, 1080], [1080, 1920], [1080, 1080], [720, 1280]]) {
  for (const position of WM.POSITIONS) {
    const w = { ...WM.NO_WATERMARK, text: k % 5 === 0 ? 'שלום עולם' : '@channel_name', position, size: [0.5, 1, 2, 3][k % 4], look: looks[k % 4], opacity: [0.8, 1, 0.4][k % 3], color: k % 2 ? '#ffffff' : '#ffe135', font: 'allo' }
    const ctx = recorder()
    WM.drawWatermark(ctx, w, width, height, null)
    result.watermark.push({ kind: 'text', width, height, position, size: w.size, look: w.look, opacity: w.opacity, text: w.text, calls: ctx.calls })
    k++
    const logo = { width: [200, 80, 400][k % 3], height: [100, 200, 50][k % 3] }
    const lw = { ...WM.NO_WATERMARK, image: 'x', position, size: [0.5, 1, 2, 3][k % 4], opacity: 0.8 }
    const c2 = recorder()
    WM.drawWatermark(c2, lw, width, height, logo)
    result.watermark.push({ kind: 'logo', width, height, position, size: lw.size, logo, calls: c2.calls })
  }
}
result.luminance = ['#ffffff', '#000000', '#ffe135', '#ff2d55', '#9b5cff', '#3df2ff', '#34e07a', '#4d8dff', '#ffb020', '#ff6fb5'].map((c) => {
  // luminance is private: the box/outline contrast it drives is visible through a recorded outline's stroke color.
  const ctx = recorder()
  WM.drawWatermark(ctx, { ...WM.NO_WATERMARK, text: 'a', look: 'outline', color: c, font: 'allo' }, 1000, 1000, null)
  return { color: c, black: ctx.strokeStyle === '#000000' }
})

// --- substyle.ts fontWeight
result.fontWeight = []
for (const f of SUB.SUB_FONTS) for (const weight of [0, 50, 100, 250, 400, 650, 800, 950]) result.fontWeight.push({ font: f.id, weight, expected: SUB.fontWeight({ font: f.id, weight }) })

// --- safezone.ts
result.zones = {}
for (const p of SAFE.PLATFORMS) result.zones[p] = SAFE.zoneOf(p)
result.applies = []
for (const aspect of ['original', '9:16', '1:1', '4:5']) for (const [w, h] of [[1080, 1920], [1920, 1080], [1000, 1750], [1080, 1080], [720, 1280], [1080, 2340], [0, 0]]) result.applies.push({ aspect, w, h, expected: SAFE.appliesTo(aspect, w, h) })

writeFileSync(path.join(out, 'picture_cases.json'), JSON.stringify(result))
console.log('picture_cases.json written')
