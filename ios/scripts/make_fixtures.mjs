// Writes the iOS tests' fixtures from the web's TypeScript modules (the reference):
//   ios/ONITTests/Fixtures/tracker_input.json     a copy of shared/vectors/tracker/bench.json
//   ios/ONITTests/Fixtures/tracker_expected.json  the web tracker's output on it (sensitive=false)
//   ios/ONITTests/Fixtures/fusion_cases.json      seeded random fuse() / nmsIou() cases
//   ios/ONITTests/Fixtures/yunet_case.json        a synthetic YuNet output and decodeYunet's faces
//   ios/ONITTests/Fixtures/sensitivity_cases.json thresholds per sensitivity, quantize, extras, sameFace, combineTracks, widen
//   ios/ONITTests/Fixtures/final_tracks.json      finaltracks.ts finalTracks (extended, sensitivity, selfie) on the tracker bench
//   ios/ONITTests/Fixtures/tiles_cases.json       tiles.ts: plan, isFlat, tileDets, tileExtras
//   ios/ONITTests/Fixtures/hybrid_cases.json      hybrid.ts strides, fused rate, stream frames; fusion.ts hybridScore, streamDets, mergeStreams
//   ios/ONITTests/Fixtures/blaze_case.json        blazeface.ts anchors, decode, weighted NMS, letterbox, faces
//   ios/ONITTests/Fixtures/flow_case.json         flow.ts pyramid / lk / lkChecked / median, and follow.worker.ts flowStep / smoothBoxes
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures.mjs
// (Node 22.18+ needs no flag.) Rerun after changing web/src/lib/tracker.ts, fusion.ts or sensitivity.ts.
import { readFileSync, writeFileSync, mkdirSync, statSync, mkdtempSync } from 'node:fs'
import os from 'node:os'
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
const S = await lib('sensitivity.ts')
const P = await lib('finaltracks.ts')
const TL = await lib('tiles.ts')
const H = await lib('hybrid.ts')
const B = await lib('blazeface.ts')
const FL = await lib('flow.ts')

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


// --- sensitivity (percent 0..100 on the iOS side, 0..1 on the web)
const sensCases = { thresholds: [], quantize: [], selfie: [], levels: [] }
for (let pct = 0; pct <= 100; pct += 5) {
  const t = S.thresholds(pct / 100)
  sensCases.thresholds.push({ pct, cut: t.cut, birth: t.birth, strong: t.strong, verified: t.verified, shortVerified: t.shortVerified })
  sensCases.selfie.push({ pct, v: S.selfieThreshold(pct / 100) })
  sensCases.levels.push({ pct, v: S.levels(pct / 100) })
}
for (const pct of [-10, 0, 1, 2, 3, 4, 5, 7, 8, 12, 13, 17, 18, 22, 47, 50, 52, 53, 97, 98, 100, 120]) sensCases.quantize.push({ pct, v: Math.round(S.quantize(pct / 100) * 100) })

const rtrack = (id, first, n, cx, cy, w, h, dx = 0, dy = 0) => {
  const boxes = []
  for (let k = 0; k < n; k++) boxes.push(f32(cx + dx * k), f32(cy + dy * k), f32(w), f32(h))
  return { id, first, boxes: new Float32Array(boxes), best: first }
}
const trk = (t) => ({ id: t.id, first: t.first, best: t.best, boxes: Array.from(t.boxes) })
const untrk = (t) => ({ ...t, boxes: Float32Array.from(t.boxes) })
// extras: pool faces, some on a kept face, some not
const extraCases = []
for (let c = 0; c < 60; c++) {
  const kept = Array.from({ length: Math.floor(between(0, 4)) }, randomDet)
  const pool = []
  for (const k of kept) if (rnd() < 0.6) pool.push(jitter(k, 0.2, between(0.2, 0.9)))
  for (let k = 0; k < Math.floor(between(0, 4)); k++) pool.push(randomDet())
  const cut = [0.25, 0.3, 0.4][c % 3]
  extraCases.push({ kept, pool, cut, out: S.extras(kept, pool, cut) })
}
const trackCases = []
for (let c = 0; c < 40; c++) {
  const mk = (id) => rtrack(id, Math.floor(between(0, 30)), Math.floor(between(3, 25)), between(0.2, 0.8), between(0.2, 0.8), between(0.05, 0.2), between(0.07, 0.25), between(-0.004, 0.004), between(-0.004, 0.004))
  const base = Array.from({ length: Math.floor(between(0, 4)) }, (_, i) => mk(i))
  const more = []
  for (const b of base) if (rnd() < 0.7) {
    // the same face, longer on either side (or a little moved)
    const pre = Math.floor(between(0, 6)), post = Math.floor(between(0, 6))
    const n = b.boxes.length / 4
    const boxes = new Float32Array((pre + n + post) * 4)
    for (let k = 0; k < pre + n + post; k++) {
      const src = Math.min(n - 1, Math.max(0, k - pre))
      for (let j = 0; j < 4; j++) boxes[k * 4 + j] = f32(b.boxes[src * 4 + j] * (rnd() < 0.2 ? between(0.9, 1.1) : 1))
    }
    more.push({ id: 0, first: b.first - pre, boxes, best: b.first - pre })
  }
  for (let k = 0; k < Math.floor(between(0, 3)); k++) more.push(mk(0))
  const pct = [10, 35, 60, 100][c % 4]
  const combined = S.combineTracks(base, more)
  const widened = S.widen(base, pct / 100, (level) => (level < 0.5 ? more.slice(0, 1) : more))
  trackCases.push({ base: base.map(trk), more: more.map(trk), combined: combined.map(trk), pct, widened: widened.map(trk) })
}
writeFileSync(path.join(out, 'sensitivity_cases.json'), JSON.stringify({ ...sensCases, extras: extraCases, tracks: trackCases }))

// --- finalTracks on the tracker bench, with extras made from its detections
// (The first 900 frames: the fixture stays small.)
const BN = 900, benchCuts = v.cuts.filter((c) => c < BN)
// Every other cut is soft (the shapes did not change): the coverage pass runs over those.
const benchSoft = benchCuts.filter((_, k) => k % 2 === 0)
const benchDets = new Map([...dets].filter(([k]) => k < BN))
const benchExtra = new Map()
for (const [i, list] of benchDets) {
  if (rnd() < 0.35) {
    const ex = []
    for (const d of list) if (rnd() < 0.5) ex.push({ ...jitter(d, 0.1, between(0.18, 0.6)), verify: 0 })
    if (rnd() < 0.3) ex.push({ ...randomDet(), score: f32(between(0.2, 0.5)) })
    if (ex.length) benchExtra.set(i, ex)
  }
}
// weak faces nothing else has: a face seen on 10 to 20 frames in a row at scores the default thresholds ignore
for (let k = 0; k < 10; k++) {
  const first = Math.floor(between(5, BN - 40)), len = Math.floor(between(10, 20)), cx = between(0.1, 0.9), cy = between(0.2, 0.8), w = between(0.04, 0.12)
  const base = between(0.28, 0.55)
  for (let i = first; i < first + len; i++) {
    const ex = benchExtra.get(i) ?? []
    ex.push({ ...det(cx + between(-0.003, 0.003), cy + between(-0.003, 0.003), w, w * 1.3, base + between(-0.03, 0.03)), verify: f32(k % 2 ? between(0.3, 0.7) : 0) })
    benchExtra.set(i, ex)
  }
}
const mapOut = (m) => Object.fromEntries([...m].map(([k, list]) => [k, list.map((d) => [d.cx, d.cy, d.w, d.h, d.score, d.verify])]))
const finalCases = []
for (const o of [
  { sensitive: false, sensitivity: 0, selfie: false },
  { sensitive: false, sensitivity: 0.5, selfie: false },
  { sensitive: false, sensitivity: 1, selfie: false },
  { sensitive: true, sensitivity: 0, selfie: false },
  { sensitive: true, sensitivity: 0.3, selfie: false },
  { sensitive: false, sensitivity: 0, selfie: true },
  { sensitive: false, sensitivity: 0.6, selfie: true },
]) {
  const tr = P.finalTracks({ n: BN, dets: benchDets, extra: benchExtra, cuts: benchCuts, softCuts: benchSoft, fps: v.fps, aspect: v.aspect, ...o })
  finalCases.push({ ...o, sensitivity: Math.round(o.sensitivity * 100), tracks: tr.map((t) => ({ id: t.id, first: t.first, count: t.boxes.length / 4, best: t.best, boxes: Array.from(t.boxes, r5), guess: (t.guess ?? []).map((g) => ({ first: g.first, boxes: Array.from(g.boxes, r5) })) })) })
}
writeFileSync(path.join(out, 'final_tracks.json'), JSON.stringify({ n: BN, fps: v.fps, aspect: v.aspect, cuts: benchCuts, soft: benchSoft, dets: mapOut(benchDets), extra: mapOut(benchExtra), cases: finalCases }))
// trackFps
const fpsCases = [[0, 1 / 30, 2 / 30, 3 / 30, 4 / 30], [0, 0.04, 0.08, 0.12], [0, 1], [0.5], [0, 0.001, 0.002], [0, 1 / 60, 2 / 60, 3 / 60, 3 / 60, 4 / 60]].map((t) => ({ times: t, nominal: 30, v: P.trackFps(t, t.length, 30) }))
writeFileSync(path.join(out, 'fps_cases.json'), JSON.stringify(fpsCases))

// --- tiles
const planCases = []
for (const [w, h, fine] of [[1920, 1080, 960], [1080, 1920, 960], [1280, 720, 960], [1280, 720, 1280], [640, 360, 640], [960, 544, 960], [1008, 576, 960], [1920, 1088, 640], [1024, 1024, 960], [3840, 2160, 960], [100, 2400, 960], [1500, 700, 960]]) {
  planCases.push({ w, h, fine, tiles: TL.tilePlan(w, h, fine) })
}
const tdCases = []
for (let c = 0; c < 40; c++) {
  const t = { x: [0, 400, 800][c % 3], y: [0, 330, 0][(c >> 1) % 3], w: 480, h: 416 }
  const fw = 1280, fh = 720
  const real = { w: Math.min(t.w, fw - t.x), h: Math.min(t.h, fh - t.y) }
  const list = Array.from({ length: Math.floor(between(0, 5)) }, () => { const w = between(0.02, 0.2); return det(between(0.02, 0.98), between(0.02, 0.98), w, w * between(1, 1.3), between(0.3, 1)) })
  tdCases.push({ tile: t, real, fw, fh, dets: list, out: TL.tileDets(list, t, real, fw, fh) })
}
const teCases = []
for (let c = 0; c < 50; c++) {
  const kept = Array.from({ length: Math.floor(between(0, 4)) }, randomDet)
  const seen = Array.from({ length: Math.floor(between(0, 3)) }, randomDet)
  const found = []
  for (const k of [...kept, ...seen]) if (rnd() < 0.6) found.push(jitter(k, 0.15, between(0.2, 1)))
  for (let k = 0; k < Math.floor(between(0, 4)); k++) found.push(randomDet())
  const cut = [0.25, 0.4][c % 2]
  teCases.push({ kept, seen, found, cut, out: TL.tileExtras(kept, seen, found, cut, 0.3) })
}
writeFileSync(path.join(out, 'tiles_cases.json'), JSON.stringify({ plans: planCases, flat: [[0, 7], [0, 8], [10, 17.9], [100, 100], [5, 200]].map(([lo, hi]) => ({ lo, hi, v: TL.isFlat(lo, hi) })), tileDets: tdCases, tileExtras: teCases }))

// --- hybrid
const fpsList = [1, 4, 5, 7.5, 10, 12, 15, 20, 23.976, 24, 25, 29.97, 30, 48, 50, 59.94, 60, 120, 240]
const hy = { stride: [], fused: [], frames: [], score: [], merge: [] }
for (const fps of fpsList) {
  hy.stride.push({ fps, base: H.baseStride(fps), baseFused: H.baseStride(fps, 2.5), for15: H.strideFor(fps, 15), for5: H.strideFor(fps, 5), rate: H.strideRate(fps, H.baseStride(fps)), reduced: [1, 2, 3, 4, 8].map((s) => H.streamReduced(fps, s)) })
  const base = H.baseStride(fps)
  hy.fused.push({ fps, alive: H.fusedRate(true, H.strideRate(fps, base), fps), dead: H.fusedRate(false, 99, fps), slow: H.fusedRate(true, 3, fps) })
}
for (const stride of [1, 2, 3, 4]) hy.frames.push({ stride, v: Array.from({ length: 13 }, (_, i) => [H.streamFrame(i, stride, false), H.streamFrame(i, stride, true)]) })
for (const s of [0.3, 0.31, 0.4, 0.5, 0.75, 0.9, 1, 0.2, 1.1]) hy.score.push({ s: f32(s), v: F.hybridScore(f32(s)) })
for (let c = 0; c < 60; c++) {
  const faces = Array.from({ length: Math.floor(between(0, 5)) }, randomDet)
  const fused = [], yn = []
  for (const f of faces) { const k = rnd(); if (k < 0.5) { fused.push({ ...jitter(f, 0.1, between(0.4, 1)), verify: f32(between(0, 1)) }); yn.push(jitter(f, 0.15, between(0.3, 1))) } else if (k < 0.75) fused.push({ ...jitter(f, 0.1, between(0.4, 1)), verify: f32(between(0, 1)) }); else yn.push(jitter(f, 0.1, between(0.3, 1))) }
  const mapped = F.streamDets(yn)
  hy.merge.push({ fused, yn, mapped, out: F.mergeStreams(fused, mapped) })
}
writeFileSync(path.join(out, 'hybrid_cases.json'), JSON.stringify(hy))

// --- BlazeFace: anchors, decode, weighted NMS, letterbox, faces
const R = 2304 * 16
const bz = []
for (let c = 0; c < 8; c++) {
  const reg = new Float32Array(R), logit = new Float32Array(2304).fill(-9)
  for (let i = 0; i < 2304; i++) { reg[i * 16] = f32(between(-20, 20)); reg[i * 16 + 1] = f32(between(-20, 20)); reg[i * 16 + 2] = f32(between(15, 120)); reg[i * 16 + 3] = f32(between(15, 120)) }
  // a few faces: a cluster of anchors around a cell, each decoding to nearly the same box
  for (let f = 0; f < 1 + (c % 4); f++) {
    const gx = Math.floor(between(6, 42)), gy = Math.floor(between(6, 42))
    const bw = between(25, 90), bh = bw * between(1, 1.3)
    for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) {
      const i = (gy + dy) * 48 + gx + dx
      reg[i * 16] = f32(-dx * 4 + between(-2, 2)); reg[i * 16 + 1] = f32(-dy * 4 + between(-2, 2)); reg[i * 16 + 2] = f32(bw + between(-3, 3)); reg[i * 16 + 3] = f32(bh + between(-3, 3))
      logit[i] = f32(between(-3, 5))
    }
  }
  // weak ones for the pool (score 0.3..0.5)
  for (let k = 0; k < 4; k++) logit[Math.floor(between(0, 2304))] = f32(between(-0.85, 0))
  const w = [640, 640, 360, 480][c % 4], h = [360, 640, 640, 270][c % 4]
  const ex = B.faces(reg, logit, w, h, true), no = B.faces(reg, logit, w, h, false)
  bz.push({ w, h, reg: Array.from(reg, (x) => x), logit: Array.from(logit), decode: B.decode(reg, logit, 0.5), nms: B.weightedNms(B.decode(reg, logit, 0.3)), lb: B.letterbox(w, h), faces: no.faces, extraFaces: ex.faces, extras: ex.extras })
}
writeFileSync(path.join(out, 'blaze_case.json'), JSON.stringify({ anchorSample: [0, 1, 47, 48, 1151, 2303].map((i) => [B.anchors[2 * i], B.anchors[2 * i + 1]]), anchorIdx: [0, 1, 47, 48, 1151, 2303], sigmoid: [-200, -3, 0, 0.7, 4, 200].map((x) => [x, B.sigmoid(x)]), cases: bz }))

// --- flow: a textured image and a shifted copy
const GW = 96, GH = 72
const blob = (x, y, cx, cy, s, a) => a * Math.exp(-((x - cx) ** 2 + (y - cy) ** 2) / (2 * s * s))
const spots = Array.from({ length: 40 }, () => [between(0, GW), between(0, GH), between(1.5, 5), between(40, 120) * (rnd() < 0.5 ? -1 : 1)])
const shot = (dx, dy, sc = 1) => {
  const px = new Uint8ClampedArray(GW * GH * 4)
  for (let y = 0; y < GH; y++) for (let x = 0; x < GW; x++) {
    let val = 128
    // sample the scene at the inverse of the motion (the scene moves by dx, dy and scales by sc about the center)
    const sx = (x - GW / 2 - dx) / sc + GW / 2, sy = (y - GH / 2 - dy) / sc + GH / 2
    for (const [cx, cy, s, a] of spots) val += blob(sx, sy, cx, cy, s, a)
    val = Math.max(0, Math.min(255, Math.round(val)))
    const i = (y * GW + x) * 4
    px[i] = val; px[i + 1] = Math.max(0, Math.min(255, val - 10)); px[i + 2] = Math.max(0, Math.min(255, val + 7)); px[i + 3] = 255
  }
  return px
}
const pa = shot(0, 0), pb = shot(2.3, -1.4, 1.03)
const ga = FL.toGray(pa, GW, GH), gb = FL.toGray(pb, GW, GH)
const pyrA = FL.pyramid(ga), pyrB = FL.pyramid(gb)
const pts = new Float32Array([30, 25, 48, 36, 60, 20, 12, 12, 90, 66, 70, 50, 33, 40, 50, 10])
const lk1 = FL.lk(pyrA, pyrB, pts), lk2 = FL.lkChecked(pyrA, pyrB, pts)
// follow.worker.ts's flowStep, iou and smoothBoxes (not exported: cut out of the file and imported from a temporary module)
const wsrc = readFileSync(path.join(root, 'web/src/workers/follow.worker.ts'), 'utf8')
const grab = (name) => {
  const a = wsrc.indexOf('\nfunction ' + name + '(')
  if (a < 0) throw new Error('follow.worker.ts has no function ' + name)
  const b = wsrc.indexOf('\n}\n', a)
  return wsrc.slice(a, b + 3).replace('\nfunction ', '\nexport function ')
}
const tmpDir = mkdtempSync(path.join(os.tmpdir(), 'onit-follow-'))
writeFileSync(path.join(tmpDir, 'follow_fns.ts'),
  `import { lkChecked, median, type Gray } from ${JSON.stringify(pathToFileURL(path.join(root, 'web/src/lib/flow.ts')).href)}\nconst GRID = 8\nconst MIN_POINTS = 8\ntype Box = [number, number, number, number]\n${grab('flowStep')}\n${grab('smoothBoxes')}\n`)
const FW = await import(pathToFileURL(path.join(tmpDir, 'follow_fns.ts')).href)
const steps = []
for (const [cx, cy, bw, bh] of [[48, 36, 30, 36], [40, 30, 24, 28], [70, 50, 20, 24], [5, 5, 10, 10]]) {
  steps.push({ cx, cy, bw, bh, out: FW.flowStep(pyrA, pyrB, cx, cy, bw, bh) })
}
const keys = [3, 4, 5, 6, 9, 10, 11, 12, 13, 20]
const vals = keys.map((k) => [0.3 + 0.01 * k, 0.5 - 0.004 * k, 0.1 + 0.002 * (k % 3), 0.15 + 0.003 * (k % 4)])
const gray8 = (px) => Array.from({ length: GW * GH }, (_, k) => px[k * 4])
writeFileSync(path.join(out, 'flow_case.json'), JSON.stringify({
  w: GW, h: GH, a: Array.from(pa), b: Array.from(pb),
  grayA: Array.from(ga.d), pyrA1: Array.from(pyrA[1].d), pyrA2: Array.from(pyrA[2].d), levels: pyrA.length,
  pts: Array.from(pts), lk: { out: Array.from(lk1.out), ok: Array.from(lk1.ok) }, lkChecked: { out: Array.from(lk2.out), ok: Array.from(lk2.ok) },
  median: [[], [3], [3, 1], [5, 1, 3], [2, 8, 4, 6]].map((m) => [m, FL.median(m)]),
  steps, smooth: { keys, vals, fps: 30, out: Array.from(FW.smoothBoxes(keys, vals, 30)) },
}))

writeFileSync(path.join(out, 'fusion_cases.json'), JSON.stringify({ fuse: cases, nms }))
writeFileSync(path.join(out, 'yunet_case.json'), JSON.stringify(yunetCase))
for (const f of ['tracker_input.json', 'tracker_expected.json', 'fusion_cases.json', 'yunet_case.json', 'sensitivity_cases.json', 'final_tracks.json', 'fps_cases.json', 'tiles_cases.json', 'hybrid_cases.json', 'blaze_case.json', 'flow_case.json']) console.log(f, Math.round(statSync(path.join(out, f)).size / 1024), 'KB')
console.log('tracks', tracks.length, 'fuse cases with output', cases.filter((c) => c.out.length).length, 'yunet faces', yunetCase.out.length)
