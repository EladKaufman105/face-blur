// Writes the iOS tests' fixtures from the web's TypeScript modules (the reference):
//   ios/ONITTests/Fixtures/tracker_input.json     a copy of shared/vectors/tracker/bench.json
//   ios/ONITTests/Fixtures/tracker_expected.json  the web tracker's output on it (sensitive=false)
//   ios/ONITTests/Fixtures/fusion_cases.json      seeded random fuse() / nmsIou() cases
//   ios/ONITTests/Fixtures/yunet_case.json        a synthetic YuNet output and decodeYunet's faces
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures.mjs
// (Node 22.18+ needs no flag.) Rerun after changing web/src/lib/tracker.ts, fusion.ts or sensitivity.ts.
import { readFileSync, writeFileSync, mkdirSync, statSync } from 'node:fs'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const T = await lib('tracker.ts')
const F = await lib('fusion.ts')

const f32 = Math.fround
const r5 = (v) => Math.round(v * 1e5) / 1e5

// --- tracker
const benchText = readFileSync(path.join(root, 'shared/vectors/tracker/bench.json'), 'utf8')
writeFileSync(path.join(out, 'tracker_input.json'), benchText)
const v = JSON.parse(benchText)
const dets = new Map()
for (const [k, list] of Object.entries(v.dets)) dets.set(Number(k), list.map(([cx, cy, w, h, score, verify]) => ({ cx, cy, w, h, score, verify })))
const tracks = T.track(v.n, dets, v.cuts, v.fps, v.aspect, false)
const expected = {
  n: v.n, fps: v.fps, aspect: v.aspect,
  tracks: tracks.map((t) => ({ id: t.id, first: t.first, count: t.boxes.length / 4, best: t.best, boxes: Array.from(t.boxes, r5) })),
}
writeFileSync(path.join(out, 'tracker_expected.json'), JSON.stringify(expected))

// --- fusion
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
const rnd = rng(20261204)
const between = (a, b) => a + (b - a) * rnd()
const det = (cx, cy, w, h, score) => ({ cx: f32(cx), cy: f32(cy), w: f32(w), h: f32(h), score: f32(score), verify: 0 })
const jitter = (d, amt, score) => det(d.cx + between(-amt, amt) * d.w, d.cy + between(-amt, amt) * d.h, d.w * between(1 - amt, 1 + amt), d.h * between(1 - amt, 1 + amt), score)
const randomDet = () => { const w = between(0.03, 0.3); return det(between(0.1, 0.9), between(0.1, 0.9), w, w * between(1, 1.4), between(0.3, 1)) }
const cases = []
for (let c = 0; c < 200; c++) {
  const faces = Array.from({ length: Math.floor(between(0, 6)) }, randomDet)
  const rf = [], yn = []
  for (const f of faces) {
    const kind = rnd()
    if (kind < 0.45) { rf.push(jitter(f, 0.15, between(0.35, 1))); yn.push(jitter(f, 0.2, between(0.4, 1))) }
    else if (kind < 0.7) rf.push(jitter(f, 0.1, between(0.35, 1)))
    else yn.push(jitter(f, 0.1, between(0.4, 1)))
  }
  for (let k = 0; k < Math.floor(between(0, 3)); k++) (rnd() < 0.5 ? rf : yn).push(randomDet())
  cases.push({ rf, yn, out: F.fuse(rf, yn) })
}
const nms = []
for (let c = 0; c < 60; c++) {
  const list = Array.from({ length: Math.floor(between(0, 12)) }, () => jitter(randomDet(), 0.3, between(0.1, 1)))
  const base = list.length ? list.slice(0, 3) : []
  for (const b of base) list.push(jitter(b, 0.2, between(0.1, 1)))
  const thr = [0.3, 0.4, 0.5][c % 3]
  nms.push({ thr, dets: list, out: F.nmsIou(list, thr) })
}

// --- YuNet decode: a few strong cells on a 640 x 640 input, picture 480 x 360 in the corner
const strides = [8, 16, 32]
const cells = []
const put = (level, col, row, cls, obj, bb) => { const cols = 640 / strides[level]; cells.push({ level, i: row * cols + col, cls: f32(cls), obj: f32(obj), bbox: bb.map(f32) }) }
put(0, 20, 15, 0.9, 0.95, [0.1, -0.2, 1.7, 1.9])
put(0, 21, 15, 0.8, 0.9, [-0.3, -0.1, 1.75, 1.9])   // overlaps the first: removed by NMS
put(1, 10, 12, 0.7, 0.8, [0.2, 0.3, 0.9, 1.0])
put(2, 3, 2, 0.95, 0.9, [0.5, 0.5, 1.0, 1.1])
put(1, 28, 20, 0.6, 0.7, [0.1, 0.1, 0.8, 0.9])      // box partly in the padding (right of 480 px)
put(0, 70, 5, 0.9, 0.9, [0.5, 0.5, 1.0, 1.0])        // wholly in the padding: none
put(1, 2, 2, 0.2, 0.3, [0, 0, 1, 1])                 // under the threshold
const levels = { cls: [], obj: [], bbox: [] }
strides.forEach((s, k) => {
  const n = (640 / s) ** 2
  levels.cls.push(new Float32Array(n)); levels.obj.push(new Float32Array(n)); levels.bbox.push(new Float32Array(n * 4))
})
for (const c of cells) { levels.cls[c.level][c.i] = c.cls; levels.obj[c.level][c.i] = c.obj; levels.bbox[c.level].set(c.bbox, c.i * 4) }
const yunetCase = { side: 640, w: 480, h: 360, threshold: 0.4, cells, out: F.decodeYunet(levels, 480, 360, 0.4) }

writeFileSync(path.join(out, 'fusion_cases.json'), JSON.stringify({ fuse: cases, nms }))
writeFileSync(path.join(out, 'yunet_case.json'), JSON.stringify(yunetCase))
for (const f of ['tracker_input.json', 'tracker_expected.json', 'fusion_cases.json', 'yunet_case.json']) console.log(f, Math.round(statSync(path.join(out, f)).size / 1024), 'KB')
console.log('tracks', tracks.length, 'fuse cases with output', cases.filter((c) => c.out.length).length, 'yunet faces', yunetCase.out.length)
