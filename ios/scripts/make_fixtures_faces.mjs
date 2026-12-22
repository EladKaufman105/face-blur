// Writes the Faces feature's iOS fixtures from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/faces_logic.json  rerun.ts (mergeRerun, mergeFlags, resample, sameFrames), reid.ts (the people
//                                            functions, groupTracks on shared/vectors/reid/cluster.json), tracks.ts applyFollow
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_faces.mjs
import { writeFileSync, mkdirSync, readFileSync } from 'node:fs'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

globalThis.__CHANNEL__ = 'release'
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const RR = await lib('rerun.ts')
const RE = await lib('reid.ts')
const TR = await lib('tracks.ts')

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
const q = (x) => Math.round(x * 64) / 64 // exact in float32 and double

/** A drifting face: n frames from `first`. */
function mk(r, id, first, n, o = {}) {
  const boxes = new Float32Array(n * 4)
  let cx = o.cx ?? 0.2 + 0.6 * r(), cy = o.cy ?? 0.2 + 0.6 * r()
  const w = o.w ?? q(0.08 + 0.1 * r()), h = o.h ?? q(w * 1.3)
  for (let k = 0; k < n; k++) {
    cx += (r() - 0.5) * 0.05; cy += (r() - 0.5) * 0.05
    boxes[k * 4] = q(cx); boxes[k * 4 + 1] = q(cy); boxes[k * 4 + 2] = w; boxes[k * 4 + 3] = h
  }
  const t = { id, first, boxes, best: first + Math.floor(n / 2) }
  Object.assign(t, o.flags ?? {})
  return t
}
const ser = (t, off) => ({ id: t.id, first: t.first, best: t.best, boxes: Array.from(t.boxes), manual: !!t.manual, scale: t.scale ?? null, edited: !!t.edited, off: off.has(t.id), person: t.person ?? null })
const inT = (t, off) => ser(t, off)
const clone = (t) => ({ ...t, boxes: new Float32Array(t.boxes) })

// ---- rerun
const rerun = []
for (let c = 0; c < 10; c++) {
  const r = rng(100 + c)
  const existing = [], off = new Set(), found = []
  const nE = 2 + Math.floor(r() * 4)
  for (let i = 0; i < nE; i++) {
    const t = mk(r, i * 2 + (c % 3), Math.floor(r() * 40), 10 + Math.floor(r() * 25))
    const roll = r()
    if (roll < 0.2) t.manual = true
    else if (roll < 0.4) t.edited = true
    else if (roll < 0.55) t.scale = r() < 0.5 ? 1.5 : 0.5
    if (r() < 0.25) off.add(t.id)
    if (r() < 0.4) t.person = Math.floor(r() * 3)
    existing.push(t)
  }
  // found: some copies of existing faces (longer, shifted start), some new faces
  for (let i = 0; i < existing.length; i++) {
    if (r() < 0.6) {
      const e = existing[i]
      const pre = Math.floor(r() * 10), post = Math.floor(r() * 10)
      const n = e.boxes.length / 4 + pre + post
      const t = { id: found.length, first: Math.max(0, e.first - pre), boxes: new Float32Array(n * 4), best: e.first }
      for (let k = 0; k < n; k++) {
        const src = Math.min(e.boxes.length / 4 - 1, Math.max(0, k - pre))
        for (let j = 0; j < 4; j++) t.boxes[k * 4 + j] = e.boxes[src * 4 + j] + (j < 2 && r() < 0.3 ? q(0.05) : 0)
      }
      t.boxes = Float32Array.from(t.boxes, (x) => Math.fround(x))
      if (r() < 0.5) t.person = i % 2
      found.push(t)
    }
  }
  const nNew = Math.floor(r() * 3)
  for (let i = 0; i < nNew; i++) { const t = mk(r, found.length, Math.floor(r() * 50), 15 + Math.floor(r() * 40)); if (r() < 0.5) t.person = 5; found.push(t) }
  for (const mode of ['add', 'replace']) {
    const firstId = c % 4 === 0 ? 20 : 0
    const m = RR.mergeRerun(existing.map(clone), new Set(off), found.map(clone), mode, firstId)
    rerun.push({
      mode, firstId,
      existing: existing.map((t) => inT(t, off)),
      found: found.map((t) => inT(t, new Set())),
      tracks: m.tracks.map((t) => ser(t, m.off)),
      added: m.added.map((t) => t.id), removed: m.removed.map((t) => t.id),
      from: [...m.from.entries()],
    })
  }
}

// ---- flags
const MODES = ['normal', 'extended', 'fast', 'selfie']
const an = (mode, o) => ({ lowConfidence: o.low, reduced: o.reduced || undefined, fast: mode === 'fast' || undefined, selfie: mode === 'selfie' || undefined, sensitive: mode === 'extended' || undefined, sensitivity: o.sens ? o.sens / 100 : undefined, times: new Float64Array(0), tracks: [] })
const modeOf = (f) => f.selfie ? 'selfie' : f.fast ? 'fast' : f.sensitive ? 'extended' : 'normal'
const flags = []
for (const a of MODES) for (const b of MODES) for (const mode of ['add', 'replace']) {
  const o1 = { low: (flags.length % 3) * 2, reduced: flags.length % 5 === 0, sens: (flags.length % 4) * 15 }
  const o2 = { low: (flags.length % 2) * 4, reduced: flags.length % 7 === 0, sens: (flags.length % 3) * 20 }
  const f = RR.mergeFlags(an(a, o1), an(b, o2), mode)
  flags.push({ mode, oldMode: a, freshMode: b, old: o1, fresh: o2, lowConfidence: f.lowConfidence ?? 0, reduced: !!f.reduced, resultMode: modeOf(f), sensitivity: Math.round((f.sensitivity ?? 0) * 100) })
}

// ---- resample / sameFrames
const resample = []
for (let c = 0; c < 6; c++) {
  const r = rng(500 + c)
  const from = [], to = []
  let t0 = 0
  for (let i = 0; i < 60; i++) { t0 += 0.033 + (r() - 0.5) * 0.002; from.push(Math.round(t0 * 1e4) / 1e4) }
  t0 = 0.004
  for (let i = 0; i < 55 + c * 3; i++) { t0 += 0.037 + (r() - 0.5) * 0.004; to.push(Math.round(t0 * 1e4) / 1e4) }
  const t = mk(r, 1, 5 + c, 25)
  const x = RR.resample(t, Float64Array.from(from), Float64Array.from(to))
  resample.push({ from, to, track: ser(t, new Set()), out: ser(x, new Set()), same: RR.sameFrames(Float64Array.from(from), Float64Array.from(from.map((v) => v + 5e-5))), notSame: RR.sameFrames(Float64Array.from(from), Float64Array.from(to)) })
}

// ---- people
const peopleCases = []
for (let c = 0; c < 8; c++) {
  const r = rng(900 + c)
  const tracks = []
  const n = 4 + Math.floor(r() * 6)
  for (let i = 0; i < n; i++) {
    const t = mk(r, i, Math.floor(r() * 80), 8 + Math.floor(r() * 40))
    if (r() < 0.2) t.manual = true
    const roll = r()
    if (roll < 0.7) t.person = Math.floor(r() * 4)
    tracks.push(t)
  }
  const off = new Set(tracks.filter(() => r() < 0.3).map((t) => t.id))
  const keys = [...new Set(tracks.map((t) => RE.personOf(t)))]
  const a = keys[Math.floor(r() * keys.length)], b = keys[Math.floor(r() * keys.length)]
  const ids = tracks.filter(() => r() < 0.4).map((t) => t.id)
  const groups = [tracks.filter((t) => !t.manual && r() < 0.5).map((t) => t.id)].filter((g) => g.length > 1)
  const lbl = (ts) => ts && ts.map((t) => ({ id: t.id, person: t.person ?? null }))
  const people = RE.peopleOf(tracks.map(clone)).map((p) => ({ key: p.key, ids: p.tracks.map((t) => t.id), first: p.first, last: p.last }))
  peopleCases.push({
    tracks: tracks.map((t) => ser(t, off)),
    a, b, ids, groups, person: keys[0],
    normalize: lbl(RE.normalizePeople(tracks.map(clone))),
    people,
    merge: lbl(RE.mergePeople(tracks.map(clone), a, b)),
    splitOut: lbl(RE.splitOut(tracks.map(clone), ids)),
    unmerge: lbl(RE.unmerge(tracks.map(clone), keys[0])),
    assign: lbl(RE.assignPeople(tracks.map(clone), groups)),
    addPeopleTo: lbl(RE.addPeopleTo(tracks.map(clone), groups, off)),
    addPeopleToFree: lbl(RE.addPeopleTo(tracks.map(clone), groups)),
    separateOff: lbl(RE.separateOff(tracks.map(clone), off, new Set(ids))),
    next: RE.nextPerson(tracks),
  })
}

// ---- grouping vectors (shared with the web and the app)
const cluster = JSON.parse(readFileSync(path.join(root, 'shared/vectors/reid/cluster.json'), 'utf8'))
const cl = cluster.cases.map((cs) => ({ name: cs.name, items: cs.items, groups: RE.groupTracks(cs.items, cluster.merge, cluster.link, cluster.minSamples), expected: cs.groups ?? cs.expected ?? null }))

// ---- follow
const follow = []
for (let c = 0; c < 12; c++) {
  const r = rng(1300 + c)
  const t = mk(r, 3, 10, 30)
  const from = 10 + Math.floor(r() * 30)
  const dir = [0, 1, -1][c % 3]
  const nres = 5 + Math.floor(r() * 25)
  const rf = dir < 0 ? Math.max(0, from - nres + 1) : from
  const res = { first: rf, boxes: new Float32Array(nres * 4) }
  for (let k = 0; k < nres * 4; k++) res.boxes[k] = q(0.1 + r() * 0.5)
  const x = TR.applyFollow(t, from, res, dir)
  follow.push({ track: ser(t, new Set()), from, dir, res: { first: res.first, boxes: Array.from(res.boxes) }, out: ser(x, new Set()) })
}

writeFileSync(path.join(out, 'faces_logic.json'), JSON.stringify({ rerun, flags, resample, peopleCases, cluster: cl, follow }))
console.log('faces_logic.json', rerun.length, 'rerun cases', cl.length, 'cluster cases')
