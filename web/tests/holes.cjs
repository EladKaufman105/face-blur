// Holes in the blur (lib/cover.ts): guessed boxes over a face lost for a moment, never over a hard cut, out through the edge or
// into another face, and never two blurs made one; nothing the tracker covers is ever lost; the notice's suspected holes and the
// places seen; and the cut detector's hard and soft cuts. Vectors: shared/vectors/tracker/holes.json (the app's HolesTest and iOS
// read them too). Pure: no browser. Run: node tests/holes.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const T = await import('./src/lib/tracker.ts')
const F = await import('./src/lib/finaltracks.ts')
const S = await import('./src/lib/sensitivity.ts')
const H = await import('./src/lib/holes.ts')
const C = await import('./src/lib/cuts.ts')
const fs = await import('node:fs')
const V = JSON.parse(fs.readFileSync('../shared/vectors/tracker/holes.json', 'utf8'))
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const last = (t) => t.first + t.boxes.length / 4 - 1
const boxesAt = (t, i) => [t, ...(t.guess ?? [])].flatMap((r) => { const k = i - r.first; return k >= 0 && k * 4 < r.boxes.length ? [[...r.boxes.slice(k * 4, k * 4 + 4)]] : [] })

const detsOf = (faces) => {
  const dets = new Map()
  for (const f of faces) for (let i = f.from; i <= f.to; i++) {
    if (!dets.has(i)) dets.set(i, [])
    dets.get(i).push({ cx: f.cx + f.dx * (i - f.from), cy: f.cy + f.dy * (i - f.from), w: f.w, h: f.h, score: f.score, verify: f.verify })
  }
  return dets
}
for (const c of V.bridge) {
  const dets = detsOf(c.faces)
  const tracks = F.finalTracks({ n: c.n, dets, cuts: c.cuts, softCuts: c.soft, fps: c.fps, aspect: c.aspect, sensitive: false, sensitivity: 0 })
  const got = tracks.map((t) => ({ first: t.first, last: last(t), guess: (t.guess ?? []).map((g) => [g.first, last(g)]), ...(t.piece ? { piece: true } : {}) }))
  if (JSON.stringify(got) !== JSON.stringify(c.expect)) fail(c.name + ': ' + JSON.stringify(got))
  // Every frame with a detection is inside a blur.
  for (const [i, l] of dets) for (const d of l) {
    if (!tracks.some((t) => boxesAt(t, i).some((b) => Math.abs(b[0] - d.cx) < b[2] / 2 && Math.abs(b[1] - d.cy) < b[3] / 2))) fail(c.name + ': a detected face is not blurred at frame ' + i)
  }
}
// In a covered hole the guessed boxes are larger than the face; the blur's own boxes are its size.
{
  const c = V.bridge[0]
  const [t] = F.finalTracks({ n: c.n, dets: detsOf(c.faces), cuts: [], fps: c.fps, aspect: c.aspect, sensitive: false, sensitivity: 0 })
  const w = t.guess[0].boxes[(82 - t.guess[0].first) * 4 + 2]
  if (!(w > c.faces[0].w * 1.3 && w <= c.faces[0].w * 2.01)) fail('the blur in a hole grows: ' + w)
  if (Math.abs(t.boxes[30 * 4 + 2] - c.faces[0].w) > 1e-4) fail('the blur outside the hole is the face\\'s size')
}

// ---- only ever more: every blur the tracker makes comes out, under the same id, box for box, in every mode and at every sensitivity
{
  let seed = 7
  const rnd = () => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed / 0x7fffffff }
  const fps = 30, aspect = 0.5625
  for (let s = 0; s < 300; s++) {
    const n = 60 + Math.floor(rnd() * 300), dets = new Map(), extra = new Map(), cuts = [], softCuts = []
    const faces = Array.from({ length: 1 + Math.floor(rnd() * 4) }, () => ({ x: 0.1 + rnd() * 0.8, y: 0.2 + rnd() * 0.6, w: 0.02 + rnd() * 0.1, on: rnd() < 0.7, left: Math.floor(rnd() * 90) }))
    for (let i = 0; i < n; i++) {
      if (rnd() < 0.02 * (s % 3)) { cuts.push(i); if (rnd() < 0.6) softCuts.push(i) }
      const l = [], e = []
      for (const f of faces) {
        f.x = Math.min(0.95, Math.max(0.05, f.x + (rnd() - 0.5) * 0.02)); f.y = Math.min(0.9, Math.max(0.1, f.y + (rnd() - 0.5) * 0.02))
        if (f.left-- <= 0) { f.on = !f.on; f.left = 3 + Math.floor(rnd() * 90) }
        if (f.on) (rnd() < 0.15 ? e : l).push({ cx: f.x, cy: f.y, w: f.w, h: f.w * 2.2, score: 0.2 + rnd() * 0.8, verify: rnd() })
      }
      dets.set(i, l); if (e.length) extra.set(i, e)
    }
    const sensitivity = [0, 0, 0.05, 0.25, 0.5, 1][s % 6], sensitive = s % 5 === 0
    const o = { n, dets, extra, cuts, fps, aspect, sensitive, sensitivity }
    // The pipeline as it is without the coverage: the tracker, then the sensitivity's steps or the tiles.
    let base = T.track(n, dets, cuts, fps, aspect, sensitive)
    const withExtras = (level) => {
      const thr = S.thresholds(level), all = new Map(dets)
      for (const [i, ex] of extra) { const more = ex.filter((d) => d.score >= thr.cut); if (more.length) all.set(i, [...(all.get(i) ?? []), ...more]) }
      return T.track(n, all, cuts, fps, aspect, sensitive, thr)
    }
    if (sensitivity > 0 && extra.size) base = S.widen(base, sensitivity, withExtras)
    else if (sensitive && extra.size) base = S.combineTracks(base, withExtras(0))
    const out = F.finalTracks({ ...o, softCuts })
    base.forEach((t, k) => {
      const u = out[k]
      if (!u || u.id !== t.id || u.first !== t.first || u.boxes.length !== t.boxes.length || t.boxes.some((v, j) => v !== u.boxes[j])) fail('random ' + s + ': a blur of the tracker changed (' + k + ')')
    })
    if (new Set(out.map((t) => t.id)).size !== out.length) fail('random ' + s + ': two blurs with one id')
  }
}

for (const c of V.holes) {
  const run = (t) => {
    const boxes = new Float32Array(t.count * 4)
    for (let k = 0; k < t.count; k++) for (let j = 0; j < 4; j++) boxes[k * 4 + j] = t.from[j] + (t.to[j] - t.from[j]) * k / Math.max(1, t.count - 1)
    return { first: t.first, boxes }
  }
  const got = H.places(H.holes(c.tracks.map((t) => ({ ...run(t), manual: !!t.manual, guess: t.guess?.map(run) })), c.cuts, c.fps, c.aspect), c.fps).map((p) => p.frame)
  if (JSON.stringify(got) !== JSON.stringify(c.expect)) fail('holes, ' + c.name + ': ' + JSON.stringify(got))
}
// ---- the places seen: three places, the middle one fixed between the taps, none is skipped
{
  const fps = 30
  const hole = (frame, x = 0.5) => ({ frame, x, y: 0.5, size: 0.1, key: frame * 4096 + Math.floor(x * 63) })
  let now = [hole(60), hole(160), hole(260)], seen = [], at = -1
  const open = () => H.unseen(now, seen, fps)
  const tap = () => { const to = H.nextPlace(open(), at); at = to.frame; seen.push(to.keys); return to.frame }
  if (tap() !== 60) fail('first place')
  now = [hole(160), hole(260)]; seen = H.stillThere(seen, now)   // fixed
  if (tap() !== 160) fail('the next place after a fix')
  now = [hole(260)]; seen = H.stillThere(seen, now)
  if (tap() !== 260) fail('the last place')
  if (open().length !== 0) fail('all seen')
  // Closed, then a place comes back (an undo) or a new one appears: it is said.
  now = [hole(60), hole(260)]; if (open().map((p) => p.frame).join() !== '60') fail('a place brought back is said again')
  // A hole beside one seen, within a second: its own, seen or not by itself, also once the seen one is fixed.
  now = [hole(60, 0.2), hole(84, 0.8)]; seen = [[now[0].key]]
  if (open().map((p) => p.frame).join() !== '84') fail('a neighbour of a seen place is hidden')
  now = [now[1]]; seen = H.stillThere(seen, now)
  if (open().map((p) => p.frame).join() !== '84') fail('a fix of the seen place hides its neighbour')
}

// ---- holes one after another never chain into one place, and Check reaches every one (a fix between the taps or not)
{
  const c = V.chain
  const track = (t) => ({ first: t.first, boxes: Float32Array.from({ length: t.count * 4 }, (_, i) => t.box[i % 4]), manual: !!t.manual })
  let tracks = c.tracks.map(track)
  const all = () => H.holes(tracks, [], c.fps, c.aspect)
  const frames = H.places(all(), c.fps).map((p) => p.frame)
  if (frames.join() !== c.expect.join()) fail('chain: places ' + frames)
  let seen = [], at = -1
  const tap = () => { const to = H.nextPlace(H.unseen(all(), seen, c.fps), at); if (!to) return null; at = to.frame; seen.push(to.keys); return to.frame }
  const got = [tap()]
  tracks = [...tracks, track(c.fix)]
  seen = H.stillThere(seen, all())
  if (H.unseen(all(), seen, c.fps).map((p) => p.frame).join() !== c.expect.slice(1).join()) fail('chain: after the fix ' + H.unseen(all(), seen, c.fps).map((p) => p.frame))
  for (let f; (f = tap()) !== null;) got.push(f)
  if (got.join() !== c.expect.join()) fail('chain: gone to ' + got)
}

// ---- several holes in one place: "check" marks only what it shows, a fix of that brings back what was marked with it, and nothing
// that was never shown is taken as seen; also after saving and loading what was seen
for (const c of V.visit.cases) {
  const { fps, aspect } = V.visit
  const track = (t) => ({ first: t.first, boxes: Float32Array.from({ length: t.count * 4 }, (_, i) => t.box[i % 4]), manual: !!t.manual })
  const before = c.tracks.map(track)
  let tracks = before, seen = [], at = -1
  const all = () => H.holes(tracks, [], fps, aspect)
  const said = (s = seen) => H.unseen(all(), s, fps).map((p) => p.frame).join()
  const tap = () => { const to = H.nextPlace(H.unseen(all(), seen, fps), at); if (!to) return null; at = to.frame; seen.push(to.keys); return to.frame }
  if (said() !== String(c.stops[0])) fail(c.name + ': at first ' + said())
  // Nothing fixed: tap by tap to the end, then quiet.
  const got = []
  for (let f; got.length < 10 && (f = tap()) !== null;) { got.push(f); if (H.unseen(all(), seen, fps).length > 1) fail(c.name + ': a tap made more places') }
  if (got.join() !== c.stops.join() || said(H.stillThere(seen, all())) !== '') fail(c.name + ': gone to ' + got)
  // The fix after the first tap.
  seen = []; at = -1
  tap()
  const saved = JSON.stringify(seen)
  tracks = [...before, track(c.fix)]
  for (const s of [seen, JSON.parse(saved)]) if (said(H.stillThere(s, all())) !== c.after.join()) fail(c.name + ': after the fix ' + said(H.stillThere(s, all())))
  seen = H.stillThere(seen, all())
  if (tap() !== c.after[0] || said() !== '') fail(c.name + ': the other after the fix ' + said())
  tracks = before
  seen = H.stillThere(seen, all())
  if (said() !== c.undone.join()) fail(c.name + ': the fix undone, said ' + said())
  // Closed: each hole on its own, so a fix of one brings back nothing.
  seen = all().map((h) => [h.key])
  tracks = [...before, track(c.fix)]
  if (said(H.stillThere(seen, all())) !== '') fail(c.name + ': closed, then a fix, said ' + said(H.stillThere(seen, all())))
}

// ---- a person beside the lost face never silences it: whole detection to notice, at 0.9 and 1.4 face heights
for (const c of V.beside.cases) {
  const { fps, aspect, w, h } = V.beside
  const gap = Math.round(c.gap * fps), n = 200 + gap, dets = new Map()
  const face = { cx: 0.3, cy: 0.4, w, h, score: 0.9, verify: 0.9 }
  for (let f = 0; f < n; f++) {
    const l = [{ ...face, cx: 0.3 + c.beside * h * aspect }]
    if (f < 100 || f >= 100 + gap) l.push(face)
    dets.set(f, l)
  }
  const tracks = F.finalTracks({ n, dets, cuts: [], softCuts: [], fps, aspect, sensitive: false, sensitivity: 0 })
  const got = H.places(H.holes(tracks, [], fps, aspect), fps).map((p) => p.frame)
  if (got.join() !== c.expect.join()) fail('beside ' + c.beside + ', ' + c.gap + ' s: ' + JSON.stringify(got))
}

// ---- the guessed boxes go everywhere their blur goes
{
  const E = await import('./src/lib/tracks.ts')
  const B = await import('./src/lib/boxes.ts')
  const R = await import('./src/lib/rerun.ts')
  const boxes = (n, cx) => Float32Array.from({ length: n * 4 }, (_, i) => [cx, 0.4, 0.1, 0.2][i % 4])
  const t = { id: 0, first: 10, boxes: boxes(10, 0.3), best: 10, guess: [{ first: 0, boxes: boxes(10, 0.3) }, { first: 20, boxes: boxes(10, 0.5) }] }
  const on = (x, i) => B.trackBoxes(x, i).length
  const near = (a, b) => Math.abs(a - b) < 1e-4
  if (on(t, 5) !== 1 || on(t, 15) !== 1 || on(t, 25) !== 1) fail('trackBoxes')
  const moved = E.shift(t, 0.1, 0)
  if (!near(B.trackBoxes(moved, 25)[0][0], 0.6) || !near(B.trackBoxes(moved, 5)[0][0], 0.4)) fail('a moved blur leaves its guessed boxes behind')
  const ended = E.setEnd(t, 14)
  if (on(ended, 25) || !on(ended, 5)) fail('an end set: the guessed boxes after it go, the ones before stay')
  const started = E.setStart(t, 14)
  if (on(started, 5) || !on(started, 25)) fail('a start set')
  const [l, r] = E.split(t, 15, 9)
  if (!on(l, 5) || on(l, 25) || on(r, 5) || !on(r, 25)) fail('split')
  const followed = E.applyFollow(t, 10, { first: 10, boxes: boxes(16, 0.6) }, 1)
  if (on(followed, 25) !== 1 || !on(followed, 5) || on(followed, 27) !== 1) fail('followed again: ' + on(followed, 25) + on(followed, 5) + on(followed, 27))
  // Frame times that differ.
  const from = Float64Array.from({ length: 30 }, (_, i) => i / 30), to = Float64Array.from({ length: 60 }, (_, i) => i / 60)
  const re = R.resample(t, from, to)
  if (!on(re, 10) || !on(re, 50) || !on(re, 30)) fail('resample')

  // A re-run: a frame a blur that was on covered never comes back turned off.
  const a = { id: 0, first: 0, boxes: boxes(30, 0.3), best: 0 }                       // the person turned this one off
  const bb = { id: 1, first: 40, boxes: boxes(20, 0.32), best: 40, guess: [{ first: 20, boxes: boxes(20, 0.3) }] }   // on, its guess over A's frames and the hole
  const found = [{ id: 0, first: 0, boxes: boxes(60, 0.3), best: 0 }]                 // the new run sees one blur, taken for A
  const m = R.mergeRerun([a, bb], new Set([0]), found, 'replace')
  for (let i = 20; i < 60; i++) {
    const shown = m.tracks.filter((x) => !m.off.has(x.id)).some((x) => B.trackBoxes(x, i).length)
    if (!shown) fail('a frame that was blurred came back turned off: ' + i)
  }
  if (m.tracks.filter((x) => !m.off.has(x.id)).some((x) => B.trackBoxes(x, 10).length)) fail('a frame only the turned-off blur had stays off')
  // The new run's guessed boxes come in with its blurs.
  const g = R.mergeRerun([], new Set(), [t], 'add')
  if (!g.tracks.some((x) => B.trackBoxes(x, 25).length)) fail('the guessed boxes of a new face are lost')
}

// ---- cuts: none, hard, soft
{
  const draw = ({ bg, rects, gain = 1, lift = 0 }) => Float32Array.from({ length: 64 * 36 }, (_, i) => {
    const x = i % 64, y = Math.floor(i / 64)
    let v = bg
    for (const [a, b, w, h, c] of rects) if (x >= a && x < a + w && y >= b && y < b + h) v = c
    return Math.min(255, Math.floor(v * gain + lift))
  })
  const d = new C.CutDetector()
  const got = V.cuts.map((p) => { const cut = d.isCutGray(draw(p)); return cut ? (d.soft ? 2 : 1) : 0 })
  if (got.join() !== V.cuts.map((p) => p.expect).join()) fail('cuts: ' + got.join())
}
console.log(JSON.stringify({ ok: V.bridge.length + V.holes.length + 1 + V.visit.cases.length + V.beside.cases.length }))
`
const out = execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..'), encoding: 'utf8' })
const r = JSON.parse(out.trim().split('\n').pop())
if (r.fail) { console.error('FAIL: ' + r.fail); process.exit(1) }
console.log('holes: ' + r.ok + ' cases ok')
