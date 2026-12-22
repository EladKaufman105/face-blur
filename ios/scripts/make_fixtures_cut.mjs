// Writes the Cut feature's iOS fixtures from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/cut_cutmap.json   cutmap.ts: addCut / addCuts / uncut / covers / cutAt / CutMap (out, src, snapKept, kept, pieces)
//   ios/ONITTests/Fixtures/cut_silence.json  silence.ts: findSilences on a synthetic signal (and its 20 ms envelope), isFiller
//   ios/ONITTests/Fixtures/cut_steady.json   camera.ts: steady() for the levels on synthetic camera motion
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_cut.mjs
import { writeFileSync, mkdirSync } from 'node:fs'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const CM = await lib('cutmap.ts')
const SI = await lib('silence.ts')
const CA = await lib('camera.ts')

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
const f32 = Math.fround
const r6 = (v) => Math.round(v * 1e6) / 1e6

// ---- cutmap
{
  const rand = rng(11)
  const cases = []
  for (let c = 0; c < 40; c++) {
    const n = Math.floor(rand() * 6)
    let ranges = []
    for (let i = 0; i < n; i++) {
      const a = r6(rand() * 20), b = r6(a + 0.05 + rand() * 3)
      ranges = CM.addCut(ranges, a, b, rand() < 0.3 ? 0.16 : 0)
    }
    const duration = 24
    const step = 1 / 30
    const probes = []
    for (let i = 0; i < 25; i++) probes.push(r6(rand() * 24))
    for (const [a, b] of ranges) probes.push(a, b, r6((a + b) / 2), r6(a - 0.01), r6(b + 0.01))
    const cm = new CM.CutMap(ranges)
    const addA = r6(rand() * 20), addB = r6(addA + 0.02 + rand() * 4)
    const joinUsed = rand() < 0.5 ? 0.16 : 0
    const many = [[r6(rand() * 20), r6(rand() * 20 + 0.3)], [r6(rand() * 20), r6(rand() * 20)], [1, 1.5], [1, 1.5]]
    const am = CM.addCuts(ranges, many)
    const un = [r6(rand() * 20), r6(rand() * 20 + 0.5)]
    cases.push({
      ranges, duration, step, probes,
      isCut: probes.map((t) => cm.isCut(t)),
      cutEnd: probes.map((t) => cm.cutEnd(t)),
      out: probes.map((t) => r6(cm.out(t))),
      src: probes.map((t) => r6(cm.src(t, duration, step))),
      snapKept: probes.map((t) => r6(cm.snapKept(t, duration, step))),
      kept: probes.slice(0, 10).map((t, i) => [t, probes[(i + 3) % probes.length], r6(cm.kept(Math.min(t, probes[(i + 3) % probes.length]), Math.max(t, probes[(i + 3) % probes.length])))]),
      pieces: probes.slice(0, 6).map((t, i) => { const e = probes[(i + 7) % probes.length]; const s = Math.min(t, e), z = Math.max(t, e); return [s, z, cm.pieces(s, z)] }),
      cutAt: probes.map((t) => CM.cutAt(ranges, t)),
      covers: probes.slice(0, 10).map((t, i) => { const e = probes[(i + 5) % probes.length]; const s = Math.min(t, e), z = Math.max(t, e); return [s, z, CM.covers(ranges, s, z)] }),
      total: CM.cutTotal(ranges),
      add: { a: addA, b: addB, join: joinUsed, result: CM.addCut(ranges, addA, addB, joinUsed) },
      addMany: { add: many, result: am.ranges, added: am.added },
      uncut: { a: un[0], b: un[1], result: CM.uncut(ranges, Math.min(un[0], un[1]), Math.max(un[0], un[1])) },
    })
    cases[cases.length - 1].uncut.a = Math.min(un[0], un[1]); cases[cases.length - 1].uncut.b = Math.max(un[0], un[1])
  }
  writeFileSync(path.join(out, 'cut_cutmap.json'), JSON.stringify({ cases }))
}

// ---- silence
{
  const rate = 500
  const rand = rng(5)
  const seconds = 14
  const x = new Float32Array(rate * seconds)
  // Speech-like bursts (loud) with pauses (near silence), some short, some long.
  const plan = [[0, 0.9, 0.0], [0.9, 2.4, 0.3], [2.4, 3.9, 0.0], [3.9, 6.0, 0.35], [6.0, 6.5, 0.0], [6.5, 8.0, 0.3], [8.0, 10.2, 0.0], [10.2, 12.0, 0.4], [12.0, 14, 0.0]]
  for (const [a, b, amp] of plan) {
    for (let i = Math.round(a * rate); i < Math.round(b * rate); i++) x[i] = f32((amp > 0 ? amp : 0.002) * (rand() * 2 - 1))
  }
  const wordsSets = [[], [[3.0, 3.4], [8.6, 8.9]], [[0.5, 1.0], [2.0, 2.5], [9.0, 9.05]]]
  const cases = []
  for (const minPause of [0.5, 0.8, 1.2]) {
    for (const words of wordsSets) cases.push({ minPause, words, ranges: SI.findSilences(x, rate, minPause, words) })
  }
  // The envelope as the web computes it inside findSilences (20 ms steps).
  const step = Math.max(1, Math.round(rate * 0.02))
  const n = Math.floor(x.length / step)
  const db = new Float32Array(n)
  for (let i = 0; i < n; i++) {
    let s = 0
    for (let j = i * step; j < (i + 1) * step; j++) s += x[j] * x[j]
    db[i] = 10 * Math.log10(Math.max(s / step, 1e-10))
  }
  const fillerWords = ['אה', 'אממ.', 'Um,', 'UH', 'אֵה', 'hello', 'שלום', 'امم', 'mm-hmm', 'ah!', 'ereh', '', 'הממ', 'er', 'עם']
  writeFileSync(path.join(out, 'cut_silence.json'), JSON.stringify({
    rate, samples: Array.from(x), db: Array.from(db), cases,
    fillers: fillerWords.map((w) => [w, SI.isFiller(w)]),
  }))
}

// ---- steady
{
  const rand = rng(21)
  const cases = []
  function motionOf(n, fps, shake, cuts, still) {
    const m = new Float32Array(2 * n)
    if (still) return m
    let vx = 0, vy = 0
    for (let i = 1; i < n; i++) {
      if (cuts.includes(i)) continue
      vx = vx * 0.6 + (rand() - 0.5) * shake
      vy = vy * 0.6 + (rand() - 0.5) * shake
      m[2 * i] = f32(vx + 0.002 * Math.sin(i / 7))
      m[2 * i + 1] = f32(vy)
    }
    return m
  }
  const setups = [
    { n: 90, fps: 30, shake: 0.01, cuts: [], aspect: 16 / 9 },
    { n: 150, fps: 30, shake: 0.02, cuts: [60, 111], aspect: 16 / 9 },
    { n: 120, fps: 24, shake: 0.004, cuts: [40], aspect: 9 / 16 },
    { n: 80, fps: 60, shake: 0.03, cuts: [], aspect: 3 / 4 },
    { n: 60, fps: 30, shake: 0, cuts: [], aspect: 1, still: true },
    { n: 2, fps: 30, shake: 0.01, cuts: [], aspect: 1 },
  ]
  for (const s of setups) {
    const motion = motionOf(s.n, s.fps, s.shake, s.cuts, s.still)
    const levels = {}
    for (const level of [1, 2, 3]) {
      const r = CA.steady(motion, s.cuts, s.aspect, s.fps, level)
      levels[level] = r ? { sx: Array.from(r.sx), sy: Array.from(r.sy), zoom: r.zoom } : null
    }
    cases.push({ n: s.n, fps: s.fps, cuts: s.cuts, aspect: s.aspect, motion: Array.from(motion), levels })
  }
  writeFileSync(path.join(out, 'cut_steady.json'), JSON.stringify({ cases }))
}
console.log('cut fixtures written')
