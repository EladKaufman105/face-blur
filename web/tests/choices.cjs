// Remembered choices and "Run detection again", the pure parts (no browser): the registry
// (shared/prefs/choices.json), what may be remembered, the list for the settings; and the merge
// of a second detection into the blurs there (Add never fewer, Replace keeps manual and edited
// blurs, the flags never weaker with Add, one id space, frames moved when the runs' frames differ).
// The app's JVM tests (RerunMergeTest, RememberedChoicesTest) check the same rules.
// Run: node tests/choices.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const C = await import('./src/lib/choicestore.ts')
const G = await import('./src/gen/choices.ts')
const R = await import('./src/lib/rerun.ts')
const S = await import('./src/lib/sensitivity.ts')
const FU = await import('./src/lib/fusion.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }

// ---- the registry
if (!G.CHOICES.length) fail('no keys')
const rr = C.keyOf(R.RERUN_KEY)
if (!rr || rr.values.map((v) => v.id).join() !== 'add,replace') fail('rerun.merge key')
for (const k of G.CHOICES) {
  if (!k.he || !k.en || k.values.length < 2) fail('a key without labels or values: ' + k.id)
  for (const v of k.values) if (!v.he || !v.en) fail('a value without labels: ' + k.id + '.' + v.id)
}
// ---- what may be remembered
if (JSON.stringify(C.parseRemembered(null)) !== '{}') fail('null')
if (JSON.stringify(C.parseRemembered('not json')) !== '{}') fail('garbage')
if (JSON.stringify(C.parseRemembered('[1]')) !== '{}') fail('array')
if (JSON.stringify(C.parseRemembered('{"rerun.merge":"nope","other":"add"}')) !== '{}') fail('unknown value or key kept')
let m = C.parseRemembered('{"rerun.merge":"replace","x":"y"}')
if (JSON.stringify(m) !== '{"rerun.merge":"replace"}') fail('valid kept: ' + JSON.stringify(m))
if (C.withChoice({}, 'rerun.merge', 'bogus') && Object.keys(C.withChoice({}, 'rerun.merge', 'bogus')).length) fail('bogus value remembered')
if (Object.keys(C.withChoice({}, 'nope', 'add')).length) fail('unknown key remembered')
m = C.withChoice({}, 'rerun.merge', 'add')
if (m['rerun.merge'] !== 'add') fail('with')
const l = C.listRemembered(m)
if (l.length !== 1 || l[0].value.id !== 'add' || l[0].key.id !== 'rerun.merge') fail('list')
if (Object.keys(C.withoutChoice(m, 'rerun.merge')).length) fail('without')
if (m['rerun.merge'] !== 'add') fail('withoutChoice changed its input')
if (C.listRemembered({}).length) fail('empty list')

// ---- the merge
let seed = 7
const rnd = () => ((seed = (seed * 1664525 + 1013904223) >>> 0) / 4294967296)
const track = (id, first, n, cx, cy, extra = {}) => {
  const boxes = new Float32Array(n * 4)
  for (let k = 0; k < n; k++) boxes.set([cx, cy, 0.1, 0.12], k * 4)
  return { id, first, boxes, best: first, ...extra }
}
const same = (a, b) => a.first === b.first && a.boxes.length === b.boxes.length && a.boxes.every((v, i) => v === b.boxes[i])
const existing = [track(0, 0, 50, 0.2, 0.3), track(1, 10, 30, 0.7, 0.3, { manual: true }), track(2, 0, 40, 0.5, 0.7, { edited: true }), track(3, 5, 20, 0.85, 0.85, { scale: 1.4 }), track(4, 60, 20, 0.4, 0.4)]
const found = [track(0, 0, 51, 0.21, 0.31), track(1, 0, 60, 0.9, 0.1), track(2, 12, 25, 0.5, 0.71), track(3, 70, 10, 0.1, 0.9)]
const off = new Set([4])
// Add: every old track as it was (the same objects), new faces appended, a face that is one there not added.
let a = R.mergeRerun(existing, off, found, 'add')
if (a.removed.length) fail('add removed')
// (found 0 is track 0's face on one more frame: that frame comes in as a new blur; no old blur is changed.)
existing.forEach((e, i) => { if (a.tracks[i] !== e) fail('add changed track ' + e.id) })
if (a.added.length !== 3) fail('add added ' + a.added.length)
if (a.tracks.length !== existing.length + 3) fail('add count')
if (new Set(a.tracks.map((t) => t.id)).size !== a.tracks.length) fail('add ids clash')
if (a.added.some((t) => existing.some((e) => e.id === t.id))) fail('add reused an id')
if (a.off.size !== 1 || !a.off.has(4)) fail('add off')
if (a.from.get(a.added[0].id) !== 0 || a.from.get(a.added[1].id) !== 1 || a.from.get(a.added[2].id) !== 3) fail('add origin: ' + [...a.from])
// Replace: the automatic ones nobody touched go (0), manual / edited / scaled / turned-off ones stay; a face that is one kept is not added.
let r = R.mergeRerun(existing, off, found, 'replace')
if (r.removed.map((t) => t.id).join() !== '0') fail('replace removed ' + r.removed.map((t) => t.id))
for (const id of [1, 2, 3, 4]) if (!r.tracks.some((t) => t.id === id && t === existing.find((e) => e.id === id))) fail('replace lost ' + id)
// found 0 matches the removed track 0 (it is added back as the new run's), 1 and 3 are new, 2 is the kept edited one.
if (r.added.length !== 3) fail('replace added ' + r.added.length)
if (!r.off.has(4)) fail('replace dropped a kept off')
// A turned-off blur that is removed leaves the off set.
r = R.mergeRerun([track(0, 0, 10, 0.5, 0.5)], new Set(), [], 'replace')
if (r.tracks.length !== 0 || r.removed.length !== 1) fail('replace with no faces found')
// Nothing there: add and replace are the same.
a = R.mergeRerun([], new Set(), found, 'add'); r = R.mergeRerun([], new Set(), found, 'replace')
if (a.tracks.length !== 4 || r.tracks.length !== 4) fail('nothing there')
// Random: Add never has fewer, and keeps every old track whole; Replace keeps every manual / edited one.
for (let i = 0; i < 400; i++) {
  const mk = (n, base) => Array.from({ length: n }, (_, k) => track(base + k, Math.floor(rnd() * 40), 5 + Math.floor(rnd() * 40), rnd(), rnd(), rnd() < 0.3 ? { manual: true } : rnd() < 0.2 ? { edited: true } : {}))
  const old = mk(Math.floor(rnd() * 6), 0), fnd = mk(Math.floor(rnd() * 6), 0)
  const offs = new Set(old.filter(() => rnd() < 0.2).map((t) => t.id))
  const ad = R.mergeRerun(old, offs, fnd, 'add')
  if (ad.tracks.length < old.length) fail('add fewer ' + i)
  // An unedited blur may only gain frames: each frame it had is there with the same box.
  old.forEach((o, k) => {
    const n = ad.tracks[k]
    if (n.id !== o.id) fail('add reordered ' + i)
    for (let f = o.first; f < o.first + o.boxes.length / 4; f++) for (let c = 0; c < 4; c++) if (n.boxes[(f - n.first) * 4 + c] !== o.boxes[(f - o.first) * 4 + c]) fail('add changed a box ' + i)
    if (R.isEdited(o, offs) && n !== o) fail('add changed an edited blur ' + i)
  })
  const rp = R.mergeRerun(old, offs, fnd, 'replace')
  for (const o of old) if (R.isEdited(o, offs) && !rp.tracks.includes(o)) fail('replace lost an edited track ' + i)
  if (new Set(rp.tracks.map((t) => t.id)).size !== rp.tracks.length) fail('replace ids clash ' + i)
  if (rp.tracks.some((t) => !t.manual && !t.edited && t.scale === undefined && !offs.has(t.id) && old.includes(t))) fail('replace kept an untouched auto track ' + i)
}

// The example that matters: a blur on frames 0-10, the same face found on 0-290: Add leaves every found frame blurred.
{
  const e = [track(0, 0, 11, 0.3, 0.3)], f = [track(0, 0, 291, 0.3, 0.3)]
  const r = R.mergeRerun(e, new Set(), f, 'add')
  if (r.tracks.length !== 2 || r.tracks[0] !== e[0] || r.added.length !== 1 || r.added[0].first !== 11 || r.added[0].boxes.length !== 280 * 4) fail('a longer found face: the rest comes in as a new blur')
  const covered = (tracks) => { const c = new Set(); for (const t of tracks) for (let i = t.first; i < t.first + t.boxes.length / 4; i++) c.add(i); return c }
  // Example 1: an edited blur on 0-10; the face found on 0-290: the blur as it is, the rest a new blur.
  const e2 = [track(0, 0, 11, 0.3, 0.3, { edited: true })]
  const r2 = R.mergeRerun(e2, new Set(), f, 'add')
  if (r2.tracks[0] !== e2[0] || r2.added.length !== 1 || r2.added[0].first !== 11 || r2.added[0].boxes.length !== 280 * 4 || r2.added[0].manual || r2.off.size) fail('an edited blur: ' + r2.added.length)
  if (covered(r2.tracks).size !== 291) fail('frames of the found face unblurred')
  // Example 2: a blur on 0-60 split at 30 (two edited blurs); the face found on 0-109.
  const e3 = [track(0, 0, 30, 0.3, 0.3, { edited: true }), track(1, 30, 31, 0.3, 0.3, { edited: true })]
  const r3b = R.mergeRerun(e3, new Set(), [track(0, 0, 110, 0.3, 0.3)], 'add')
  if (r3b.tracks[0] !== e3[0] || r3b.tracks[1] !== e3[1] || r3b.added.length !== 1 || covered(r3b.tracks).size !== 110) fail('split blur')
  // In the middle: both ends come in.
  const r4 = R.mergeRerun([track(0, 40, 21, 0.3, 0.3, { scale: 1.2 })], new Set(), [track(0, 0, 110, 0.3, 0.3)], 'add')
  if (r4.added.length !== 2 || covered(r4.tracks).size !== 110) fail('both ends')
  // A matching blur turned off: the new blur is turned off too, and listed.
  const e5 = [track(0, 0, 11, 0.3, 0.3)]
  const r5 = R.mergeRerun(e5, new Set([0]), f, 'add')
  if (r5.added.length !== 1 || !r5.off.has(0) || !r5.off.has(r5.added[0].id) || r5.tracks.length !== 2) fail('off blur')
  // A blur that drifted off the face covers nothing where it drifted: fewer than half the frames, more than half, in the middle.
  const drift = (from, to) => { const t = track(0, 0, 100, 0.3, 0.3); for (let k = from; k <= to; k++) t.boxes.set([0.8, 0.8, 0.1, 0.12], k * 4); return t }
  for (const [from, to] of [[70, 99], [30, 99], [30, 60]]) {
    const rd = R.mergeRerun([drift(from, to)], new Set(), [track(0, 0, 100, 0.3, 0.3)], 'add')
    const onFace = new Set()
    for (const t of rd.tracks) for (let i = t.first; i < t.first + t.boxes.length / 4; i++) if (Math.abs(t.boxes[(i - t.first) * 4] - 0.3) < 0.05) onFace.add(i)
    if (onFace.size !== 100) fail('drift ' + from + '-' + to + ': ' + onFace.size)
  }
  // The new blur is off only when the nearest matching blur is: a blur split in 0-30 (off) and 31-60 (on), the face found on 0-109.
  {
    const e = [track(0, 0, 31, 0.3, 0.3, { edited: true }), track(1, 31, 30, 0.3, 0.3, { edited: true })]
    const rr = R.mergeRerun(e, new Set([0]), [track(0, 0, 110, 0.3, 0.3)], 'add')
    if (rr.added.length !== 1 || rr.added[0].first !== 61 || rr.off.has(rr.added[0].id) || !rr.off.has(0)) fail('nearest blur decides off: ' + JSON.stringify([...rr.off]))
  }
  // Random: for every found frame, a blur that is on has a box on the face there, or the nearest matching blur is off (here: no blur is off).
  for (let i = 0; i < 300; i++) {
    const a0 = Math.floor(rnd() * 40), n0 = 3 + Math.floor(rnd() * 60), d0 = Math.floor(rnd() * n0)
    const ex = drift(0, -1); ex.first = a0; ex.boxes = new Float32Array(n0 * 4); for (let k = 0; k < n0; k++) ex.boxes.set(k >= d0 && k < d0 + Math.floor(rnd() * 40) ? [0.8, 0.8, 0.1, 0.12] : [0.3, 0.3, 0.1, 0.12], k * 4)
    if (rnd() < 0.5) ex.edited = true
    const fd = track(0, Math.floor(rnd() * 30), 5 + Math.floor(rnd() * 80), 0.3, 0.3)
    const rr = R.mergeRerun([ex], new Set(), [fd], 'add')
    const on = new Set()
    for (const t of rr.tracks) for (let k = t.first; k < t.first + t.boxes.length / 4; k++) if (Math.abs(t.boxes[(k - t.first) * 4] - 0.3) < 0.05) on.add(k)
    for (let k = fd.first; k < fd.first + fd.boxes.length / 4; k++) if (!on.has(k)) fail('a found frame has no blur on the face ' + i)
  }
  // Random: Add never leaves a found frame unblurred, unless a matching blur is off.
  for (let i = 0; i < 300; i++) {
    const a0 = Math.floor(rnd() * 40), f0 = Math.floor(rnd() * 30)
    const ex = track(0, a0, 3 + Math.floor(rnd() * 40), 0.3, 0.3, rnd() < 0.5 ? { edited: true } : {})
    const fd = track(0, f0, 5 + Math.floor(rnd() * 80), 0.3, 0.3)
    const rr = R.mergeRerun([ex], new Set(), [fd], 'add')
    const c = covered(rr.tracks)
    for (let k = fd.first; k < fd.first + fd.boxes.length / 4; k++) if (!c.has(k)) fail('a found frame is unblurred ' + i)
  }
  // Per frame: an OFF blur's box does not cover an ON blur's drifted frames, and on/off follows the nearest blur frame by frame.
  const FACE = [0.5, 0.5, 0.2, 0.2], FAR = [0.1, 0.1, 0.05, 0.05]
  const tb = (id, a, b, fn, extra = {}) => {
    const n = b - a + 1, boxes = new Float32Array(n * 4)
    for (let k = 0; k < n; k++) boxes.set(fn(a + k), k * 4)
    return { id, first: a, boxes, best: a, ...extra }
  }
  const runsOf = (r) => r.added.map((t) => [t.first, t.first + t.boxes.length / 4 - 1, r.off.has(t.id)]).sort((x, y) => x[0] - y[0])
  {
    const m = tb(1, 0, 19, (i) => (i < 12 ? FACE : FAR)), k = tb(2, 12, 19, () => FACE, { edited: true })
    const r = R.mergeRerun([m, k], new Set([2]), [tb(0, 0, 19, () => FACE)], 'add')
    if (JSON.stringify(runsOf(r)) !== '[[12,19,false]]') fail('case 1: ' + JSON.stringify(runsOf(r)))
    const k2 = tb(1, 0, 3, (i) => (i < 2 ? FACE : FAR), { edited: true }), m2 = tb(2, 100, 150, () => FACE)
    const r2 = R.mergeRerun([k2, m2], new Set([1]), [tb(0, 0, 150, () => FACE)], 'add')
    if (JSON.stringify(runsOf(r2)) !== '[[2,51,true],[52,99,false]]') fail('case 2: ' + JSON.stringify(runsOf(r2)))
  }
  // Random: several matching blurs, mixed on and off, with drift; every found frame is covered by an ON blur's box on the face, or the
  // nearest matching blur is OFF and an OFF blur covers it.
  for (let i = 0; i < 600; i++) {
    const ex = [], offs = new Set()
    const cnt = 2 + Math.floor(rnd() * 3)
    for (let j = 0; j < cnt; j++) {
      const a = Math.floor(rnd() * 120), b = a + 2 + Math.floor(rnd() * 48), d0 = a + Math.floor(rnd() * (b - a + 3)), d1 = d0 + Math.floor(rnd() * 30)
      ex.push(tb(j, a, b, (k) => (k >= d0 && k <= d1 ? FAR : FACE), rnd() < 0.5 ? { edited: true } : {}))
      if (rnd() < 0.33) offs.add(j)
    }
    const fa = Math.floor(rnd() * 100), fd = tb(0, fa, fa + 5 + Math.floor(rnd() * 115), () => FACE)
    const matching = ex.filter((t) => S.sameFace(t, fd))
    if (!matching.length) continue
    const r = R.mergeRerun(ex, offs, [fd], 'add')
    const lastOf = (t) => t.first + t.boxes.length / 4 - 1
    const over = (t, k) => { if (k < t.first || k > lastOf(t)) return false; const q = (k - t.first) * 4; return FU.iou({ cx: t.boxes[q], cy: t.boxes[q + 1], w: t.boxes[q + 2], h: t.boxes[q + 3] }, { cx: FACE[0], cy: FACE[1], w: FACE[2], h: FACE[3] }) > S.SAME_FACE_IOU }
    for (let k = fd.first; k <= lastOf(fd); k++) {
      const gap = (t) => (lastOf(t) < k ? k - lastOf(t) : t.first > k ? t.first - k : 0)
      const best = Math.min(...matching.map(gap))
      const nearestOff = matching.filter((t) => gap(t) === best).every((t) => offs.has(t.id))
      const isOff = (t) => r.off.has(t.id)
      const ok = r.tracks.some((t) => !isOff(t) && (matching.includes(t) || r.added.includes(t)) && over(t, k)) ||
        (nearestOff && r.tracks.some((t) => isOff(t) && (matching.includes(t) || r.added.includes(t)) && over(t, k)))
      if (!ok) fail('mixed blurs: found frame ' + k + ' uncovered, round ' + i)
    }
  }
  // before and after
  const r3 = R.mergeRerun([track(0, 10, 11, 0.3, 0.3)], new Set(), [track(0, 0, 40, 0.3, 0.3)], 'add')
  if (r3.tracks.length !== 3 || covered(r3.tracks).size !== 40) fail('before and after')
}

// ---- the flags
const A = (o) => ({ times: new Float64Array(0), width: 1, height: 1, fps: 30, tracks: [], ...o })
let f = R.mergeFlags(A({ fast: true, lowConfidence: 3, sensitivity: 0.5 }), A({ fast: false, reduced: false, lowConfidence: 1, sensitivity: 0.2 }), 'add')
if (!f.fast || f.lowConfidence !== 3 || f.sensitivity !== 0.5) fail('add flags are the stricter: ' + JSON.stringify(f))
f = R.mergeFlags(A({}), A({ selfie: true, reduced: true }), 'add')
if (!f.selfie || !f.reduced) fail('add takes the new run\\'s notices')
f = R.mergeFlags(A({ fast: true, lowConfidence: 3 }), A({ fast: false, selfie: true, lowConfidence: 0 }), 'replace')
if (f.fast || !f.selfie || f.lowConfidence) fail('replace takes the new run\\'s flags: ' + JSON.stringify(f))

// ---- frames
const t1 = Float64Array.from({ length: 100 }, (_, i) => i / 30)
if (!R.sameFrames(t1, Float64Array.from(t1))) fail('same frames')
if (R.sameFrames(t1, t1.subarray(0, 99))) fail('different length is the same frames')
const t2 = Float64Array.from({ length: 50 }, (_, i) => i / 15)
const rs = R.resample(track(0, 20, 31, 0.3, 0.3), t1, t2)
// frames 20..50 at 30 fps = 0.667 s .. 1.667 s = frames 10..25 at 15 fps.
if (rs.first !== 10 || rs.boxes.length / 4 !== 16 || rs.boxes[0] !== Float32Array.of(0.3)[0]) fail('resample ' + rs.first + ' ' + rs.boxes.length / 4)
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('choices: ok')
