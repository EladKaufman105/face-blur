// The faces found so far, for the preview that plays while the faces are searched for (lib/partial.ts): at any point of a run, every frame the preview may show (older than the
// open tail) is blurred at least as the finished detection blurs it - every point of the final box's ellipse is inside the union of the preview's ellipses (its tracks and its
// safety cover) - in every mode (normal, fast, extended, a sensitivity above 0, selfie), at a constant and a variable frame rate, with weak and stray detections in dropouts,
// cuts and fast motion. The final tracks are what the worker's own function (`finalTracks`) gives; the preview runs the same one over the detections so far. Four fixed scenes
// are the review's: a stray detection in a dropout (cx1), a weak extra of a sensitivity above 0 (cx2b) and of extended detection (cx2c), a variable frame rate (cx3). Pure: no browser.
// Run: node tests/partialtracks.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const T = await import('./src/lib/tracker.ts')
const P = await import('./src/lib/partial.ts')
const S = await import('./src/lib/sensitivity.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const det = (cx, cy, w, h, score, verify = 0) => ({ cx, cy, w, h, score, verify })
let seed = 7
const rnd = () => ((seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648)

const boxOf = (t, f) => { const k = f - t.first; return k < 0 || k * 4 >= t.boxes.length ? null : [t.boxes[k * 4], t.boxes[k * 4 + 1], t.boxes[k * 4 + 2], t.boxes[k * 4 + 3]] }
// A point is blurred by a box when it is inside the box's ellipse (a little grown: the same ellipse, drawn from floats).
const inEll = (b, x, y) => { const dx = (x - b[0]) / (b[2] / 2), dy = (y - b[1]) / (b[3] / 2); return dx * dx + dy * dy <= 1.02 }
// The preview's boxes at a frame: its tracks and its cover.
const previewAt = (p, f) => {
  const out = []
  for (const t of p.tracks) { const b = boxOf(t, f); if (b) out.push(b) }
  const cv = P.coverAt(p.cover ? [p.cover] : null, f)
  if (cv) for (let k = 0; k < cv.length; k += 4) out.push([cv[k], cv[k + 1], cv[k + 2], cv[k + 3]])
  return out
}
const coverOnlyAt = (p, f) => { const cv = P.coverAt(p.cover ? [p.cover] : null, f); const o = []; if (cv) for (let k = 0; k < cv.length; k += 4) o.push([cv[k], cv[k + 1], cv[k + 2], cv[k + 3]]); return o }
// The final box's ellipse, its centre and 16 points of its edge (the blur's own shape), is inside the union of the preview's.
// (As the editor draws it, ellipseFor in lib/renderer.ts: the centre is moved up by 6% of the height and the height grown by 1.18; the padding is the same for both and cancels.)
const drawn = (b) => [b[0], b[1] - 0.06 * b[3], b[2], b[3] * 1.18]
const covered = (prev0, b0) => {
  const prev = prev0.map(drawn), b = drawn(b0)
  for (let k = -1; k < 16; k++) {
    const x = k < 0 ? b[0] : b[0] + Math.cos((k / 16) * Math.PI * 2) * b[2] / 2 * 0.98, y = k < 0 ? b[1] : b[1] + Math.sin((k / 16) * Math.PI * 2) * b[3] / 2 * 0.98
    if (!prev.some((q) => inEll(q, x, y))) return false
  }
  return true
}
let checked = 0, scenes = 0, tails = 0, mx = 0
const run = (name, sc) => {
  const { n, times, dets, extra, cuts, aspect, sensitivity, sensitive, selfie, fronts } = sc
  const fps = P.trackFps(times, n, 30)
  const useExtra = extra.size > 0
  const finalT = P.finalTracks({ n, dets, extra: useExtra ? extra : undefined, cuts, fps, aspect, sensitive, sensitivity, selfie })
  scenes++
  const cache = P.newCoverCache()
  let chunks = []
  const cache2 = P.newCoverCache()
  let chunks2 = []
  for (const frontier of [...fronts].sort((a, b) => a - b)) {
    const args = { times, dets, extra: useExtra ? extra : undefined, cuts, frontier, fps, aspect, sensitive, sensitivity, selfie }
    const p = P.partialTracks(args)
    // A run keeps its cover between posts: made again from the frames it has, it is the same.
    const q = P.partialTracks(args, cache)
    if (!p || !q) { if (p || q) fail(name + ': the cache changes whether there is a preview'); continue }
    // (A cache posts only the frames made since the last post: the chunks together are the cover made in one go.)
    chunks = q.cover ? P.addCover(chunks, q.cover) : chunks
    // The same cover made a few frames a post (a crowd's time limit): the chunks together are the cover made in one go, and the preview reaches as far as it was made.
    if (p.cover && sc.deep !== false) {
      const want = p.cover.start.length - 2
      let guard = 0
      while (cache2.last < want && guard++ < 2000) { const r = P.coverBoxes({ n: frontier + 1, dets, extra: useExtra ? extra : undefined, cuts, fps, aspect, last: want, floor: Math.min(S.thresholds(sensitivity).cut, selfie ? S.selfieThreshold(sensitivity) : 1), budgetMs: 0 }, cache2); chunks2 = P.addCover(chunks2, r) }
      for (let f = 0; f <= want; f++) { const a = P.coverAt([p.cover], f), b = P.coverAt(chunks2, f); if (!b || a.length !== b.length || a.some((v, i) => v !== b[i])) fail(name + ': the cover made a few frames at a time differs at frame ' + f) }
      if (Number.isFinite(p.until) && P.coverAt(chunks2, want + 1) !== null) fail(name + ': the chunks hold a frame that was not made')
      for (let f = 0; f <= want; f++) if (P.coverAt([p.cover], f).length / 4 > P.MAX_SHAPES) fail(name + ': more shapes than the cap on frame ' + f)
    }
    if (p.cover) for (let f = 0; f + 1 < p.cover.start.length; f++) {
      const a = P.coverAt([p.cover], f), b = P.coverAt(chunks, f)
      if (!b || a.length !== b.length || a.some((v, i) => v !== b[i])) fail(name + ': the cached cover differs at frame ' + f + ' (frontier ' + frontier + ')')
    }
    if (p.times.length !== frontier + 1) fail(name + ': the times are not the frames so far')
    // The newest frame final is at least the link gap and the smoothing behind the newest detection, and a frame of it.
    const behind = times.filter((t) => t > p.until).length - (times.length - 1 - frontier)
    if (Number.isFinite(p.until) && (behind < Math.floor(1.2 * fps) || p.until > times[frontier])) fail(name + ': until is too near the newest frame (' + behind + ' frames behind)')
    if (!Number.isFinite(p.until) && p.until !== -Infinity) fail(name + ': until')
    for (const t of finalT) {
      for (let f = t.first; f < t.first + t.boxes.length / 4; f++) {
        if (times[f] > p.until) { tails++; continue }
        checked++
        mx = Math.max(mx, p.cover ? p.cover.boxes.length / 4 / Math.max(1, p.cover.start.length) : 0)
        // (The cover alone holds every final blur: the tracks are only the tighter blur drawn where there are few of them.)
        if (!covered(coverOnlyAt(p, f), boxOf(t, f))) fail(name + ' (cover alone) frame ' + f + ' of ' + n + ': the finished blur [' + boxOf(t, f).map((v) => v.toFixed(3)) + '] is not inside the cover')
        if (!covered(previewAt(p, f), boxOf(t, f))) fail(name + ' frame ' + f + ' of ' + n + ' (frontier ' + frontier + ', ' + fps.toFixed(1) + ' fps, track ' + t.id + ', sens ' + sensitivity + ', sensitive ' + sensitive + ', selfie ' + !!selfie + '): the finished blur [' + boxOf(t, f).map((v) => v.toFixed(3)) + '] is not inside the preview ' + JSON.stringify(previewAt(p, f).map((q) => q.map((v) => +v.toFixed(3)))))
      }
    }
    if ((Number.isFinite(p.until) && P.frameFinal(p, p.until + 1e-3)) || !P.frameFinal(p, p.until) || P.frameFinal(null, 0)) fail('frameFinal ' + p.until + ' ' + name)
  }
}
const uniform = (fps, n) => Array.from({ length: n }, (_, i) => i / fps)
const mkMap = (n, step) => { const m = new Map(); for (let f = 0; f < n; f += step) m.set(f, []); return m }

// ---- The review's four scenes ----
{
  // cx1: a stray detection in a dropout, 1.4 face widths away; the face weak after it (accepted only late).
  const fps = 30, n = 360, W = 0.08, times = uniform(fps, n), dets = mkMap(n, 2)
  for (let f = 0; f <= 150; f += 2) dets.get(f).push(det(0.5, 0.5, W, W, 0.9))
  dets.get(164).push(det(0.5 + 1.4 * W, 0.5, W, W, 0.5))
  for (let f = 178; f < n; f += 2) dets.get(f).push(det(0.5, 0.5, W, W, f < 255 ? 0.55 : 0.9))
  run('cx1', { n, times, dets, extra: new Map(), cuts: [], aspect: 1, sensitivity: 0, sensitive: false, fronts: [240, 300, 359] })
}
for (const [name, sens, sensitive] of [['cx2b', 1, false], ['cx2c', 0, true]]) {
  // A face moving right, a dropout, back 1.45 widths lower; a weak extra detection (only a sensitivity above 0 / extended detection counts it) above where it would be.
  const fps = 30, n = 360, W = 0.08, times = uniform(fps, n), dets = mkMap(n, 2), extra = new Map()
  for (let f = 0; f <= 120; f += 2) dets.get(f).push(det(0.3 + 0.1 * f / fps, 0.5, W, W, 0.9))
  for (let f = 138; f < n; f += 2) dets.get(f).push(det(0.3 + 0.1 * f / fps, 0.5 + 1.45 * W, W, W, 0.9))
  extra.set(138, [det(0.3 + 0.1 * 138 / fps, 0.5 - 1.2 * W, W, W, S.MOST.cut + 0.01, 0.9)])
  extra.set(130, [det(0.3 + 0.1 * 130 / fps, 0.5 + 0.3 * W, W, W, S.MOST.cut + 0.05, 0.9)])
  run(name, { n, times, dets, extra, cuts: [], aspect: 1, sensitivity: sens, sensitive, fronts: [200, 300, 359] })
}
{
  // cx3: a variable frame rate (24 fps for 6 s, then 30 fps), the detector misses a still face from 2.0 to 3.35 s.
  const times = []
  for (let t = 0; t < 6 - 1e-9; t += 1 / 24) times.push(t)
  for (let t = 6; t < 18; t += 1 / 30) times.push(t)
  const n = times.length, dets = mkMap(n, 2)
  for (let f = 0; f < n; f += 2) if (times[f] < 2.0 || times[f] > 3.35) dets.get(f).push(det(0.5, 0.5, 0.08, 0.08, 0.9))
  run('cx3', { n, times, dets, extra: new Map(), cuts: [], aspect: 1, sensitivity: 0, sensitive: false, fronts: [times.findIndex((t) => t >= 8), n - 1] })
}

// ---- A pan that speeds up, a face accepted only late: whatever the speed between two detections (the review's r2f), up to 2.5 face widths a frame ----
for (const strong of [false, true]) for (const stride of [2, 3, 4]) for (const vmax of [0.6, 1.0, 1.5, 2.0, 2.5]) {
  const fps = 30, n = 330, W = 0.012, ramp = 30, times = uniform(fps, n), dets = mkMap(n, stride)
  const vel = (f) => (f < 30 ? 0 : f < 30 + ramp ? (vmax * (f - 30)) / ramp : f < 75 ? vmax : f < 75 + ramp ? vmax * (1 - (f - 75) / ramp) : 0)
  let x = 0.03; const xs = []
  for (let f = 0; f < n; f++) { xs.push(x); x += vel(f) * W }
  for (let f = 0; f < n; f += stride) dets.get(f).push(det(xs[f], 0.5, W, W, strong || f >= 200 ? 0.9 : 0.55))
  const fronts = []; for (let f = 100; f < n; f += 5) fronts.push(f)
  run('pan ' + (strong ? 'strong' : 'late') + ' stride ' + stride + ' vmax ' + vmax, { n, times, dets, extra: new Map(), cuts: [], aspect: 1, sensitivity: 0, sensitive: false, fronts })
}

// ---- Crowds: many faces, sitting and walking: the cover stays within its shape cap and still holds every final blur ----
for (const [kind, faces] of [['sitting', 6], ['sitting', 12], ['walking', 8], ['walking', 16]]) {
  const fps = 30, n = 240, times = uniform(fps, n), dets = mkMap(n, 2)
  for (let k = 0; k < faces; k++) {
    const x0 = 0.06 + 0.88 * ((k + 0.5) / faces), y0 = 0.25 + 0.5 * rnd(), vx = kind === 'walking' ? (rnd() - 0.5) * 0.006 : 0, vy = kind === 'walking' ? (rnd() - 0.5) * 0.003 : 0, w = 0.05 + 0.03 * rnd()
    for (let f = 0; f < n; f += 2) {
      if (rnd() < 0.15) continue
      dets.get(f).push(det(Math.min(0.97, Math.max(0.03, x0 + vx * f)), Math.min(0.97, Math.max(0.03, y0 + vy * f)), w, w * 1.2, 0.8 + 0.15 * rnd(), 0.9))
    }
  }
  run('crowd ' + kind + ' ' + faces, { n, times, dets, extra: new Map(), cuts: [], aspect: 1, sensitivity: 0, sensitive: false, fronts: [120, 180, 239] })
}
// A frame's boxes are merged: overlapping ones into one ellipse around them all, the nearest until the cap; every box given stays inside one returned.
{
  const rr = () => rnd()
  for (let t = 0; t < 300; t++) {
    const k = 1 + Math.floor(rr() * 80), boxes = Array.from({ length: k }, () => [rr(), rr(), 0.02 + rr() * 0.2, 0.02 + rr() * 0.2])
    const m = P.mergeShapes(boxes)
    if (m.length > P.MAX_SHAPES) fail('mergeShapes: ' + m.length + ' shapes')
    for (const b of boxes) for (let q = -1; q < 16; q++) {
      const x = q < 0 ? b[0] : b[0] + Math.cos((q / 16) * Math.PI * 2) * b[2] / 2 * 0.99, y = q < 0 ? b[1] : b[1] + Math.sin((q / 16) * Math.PI * 2) * b[3] / 2 * 0.99
      if (!m.some((c) => inEll(c, x, y))) fail('mergeShapes: a box is not inside the merged shapes (' + k + ' boxes)')
    }
  }
}

// ---- Random scenes ----
for (let sc = 0; sc < 150; sc++) {
  const fps = [12, 24, 25, 30, 60][Math.floor(rnd() * 5)]
  const n = Math.round(fps * (6 + rnd() * 8))
  const aspect = rnd() < 0.5 ? 1 : 16 / 9
  // A third of the scenes have a variable frame rate: the rate changes once or twice (a phone in the dark, a screen recording).
  let times
  if (rnd() < 0.35) {
    const alt = fps * (0.6 + rnd() * 0.9)
    const at = Math.floor(n * (0.2 + rnd() * 0.5))
    times = []
    let t = 0
    for (let i = 0; i < n; i++) { times.push(t); t += 1 / (i < at ? fps : alt) }
  } else times = uniform(fps, n)
  const dets = new Map(), extra = new Map()
  const mode = ['normal', 'normal', 'sens', 'extended', 'selfie', 'fast'][Math.floor(rnd() * 6)]
  const sens = mode === 'sens' || mode === 'selfie' ? [0.3, 0.7, 1][Math.floor(rnd() * 3)] : 0
  const sensitive = mode === 'extended'
  const selfie = mode === 'selfie'
  const stride = Math.max(1, Math.round(fps / (8 + rnd() * 8)))
  const cuts = []
  for (let c = Math.floor(rnd() * 3); c > 0; c--) cuts.push(1 + Math.floor(rnd() * (n - 2)))
  for (let f = 0; f < n; f += stride) dets.set(f, [])
  const addDet = (f, d) => { if (!dets.has(f)) return; if (d.score >= (selfie ? 0.5 : 0.4)) dets.get(f).push(d); else if (d.score >= S.MOST.cut) extra.set(f, [...(extra.get(f) ?? []), d]) }
  const nf = 1 + Math.floor(rnd() * 4)
  for (let q = 0; q < nf; q++) {
    const a = Math.floor(rnd() * n * 0.7), b = Math.min(n - 1, a + 6 + Math.floor(rnd() * n * 0.6))
    const x0 = 0.1 + rnd() * 0.8, y0 = 0.1 + rnd() * 0.8, ax = rnd() < 0.3 ? (rnd() - 0.5) * 0.0004 : 0, vx = (rnd() - 0.5) * (rnd() < 0.5 ? 0.003 : 0.02) * 12 / fps, vy = (rnd() - 0.5) * 0.01 * 12 / fps, w = 0.03 + rnd() * 0.1, mean = 0.2 + rnd() * 0.75, drop = rnd() * 0.5, sz = rnd() < 0.5 ? 0 : 0.25 + rnd() * 0.3
    // A stretch with no detection at all (0.4 to 1.4 s: a face behind something, a detector dropout), in half of the faces; strays in it (a weak detection near the face, or far).
    const gapAt = a + Math.floor(rnd() * (b - a)), gapLen = Math.round(fps * (0.4 + rnd())), gapOn = rnd() < 0.5
    for (let f = a; f <= b; f++) {
      if (f % stride) continue
      const inGap = gapOn && f >= gapAt && f < gapAt + gapLen
      if (inGap) {
        if (rnd() < 0.3) { const k = 0.6 + rnd() * 2; addDet(f, det(x0 + vx * (f - a) + (rnd() < 0.5 ? k : -k) * w, y0 + vy * (f - a) + (rnd() - 0.5) * 2 * w, w * (0.8 + rnd() * 0.5), w * (0.8 + rnd() * 0.5), 0.3 + rnd() * 0.4, rnd() * 0.7)) }
        continue
      }
      if (rnd() < drop * (Math.sin(f / 9) > 0.6 ? 1 : 0.1)) continue
      const sc2 = Math.min(1, Math.max(0, mean + (rnd() - 0.5) * 0.4)), v = Math.min(1, Math.max(0, sc2 + (rnd() - 0.5) * 0.3))
      const wz = w * (1 + sz * Math.sin(f / (12 + q * 5))) * (1 + (rnd() - 0.5) * 0.1)
      addDet(f, det(x0 + vx * (f - a) + ax * (f - a) * (f - a) + (rnd() - 0.5) * 0.004, y0 + vy * (f - a), wz, wz, sc2, v))
    }
  }
  for (let c = Math.floor(rnd() * 15); c > 0; c--) { const f = stride * Math.floor(rnd() * n / stride); dets.get(f)?.push(det(rnd(), rnd(), 0.04, 0.04, 0.4 + rnd() * 0.3, rnd() * 0.6)) }
  // Six frontiers at random, and (in the first 40 scenes) every third frame of the run: the frontier in a gap, just after one, at a track's end, wherever it is.
  const fronts = Array.from({ length: 6 }, () => Math.floor(n * (0.15 + 0.85 * rnd())) - 1)
  if (sc < 40) for (let f = 4; f < n; f += 7) fronts.push(f)
  run('scene ' + sc + ' (' + mode + ')', { deep: sc < 30, n, times, dets, extra, cuts, aspect, sensitivity: sens, sensitive, selfie, fronts })
}
if (checked < 15000 || tails < 500) fail('the scenes checked too little: ' + checked + ' frames, ' + tails + ' in the open tail')
// Nothing yet: no preview of one frame; and none shown before a frame is final.
if (P.partialTracks({ times: [0], dets: new Map(), cuts: [], frontier: 0, fps: 30, aspect: 1, sensitive: false, sensitivity: 0 }) !== null) fail('a preview of one frame')
// The frame rate is the container's: the same whatever order the times come in (B-frames) and whatever part is known.
if (P.trackFps([0, 0.2, 0.1, 0.3, 0.4], 5, 30) !== P.trackFps([0, 0.1, 0.2, 0.3, 0.4], 5, 30)) fail('trackFps depends on the order')
console.log(JSON.stringify({ ok: true, scenes, checked, tails }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..'), maxBuffer: 1 << 26 }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log(`partialtracks: ok (${r.scenes} scenes, ${r.checked} frames checked, ${r.tails} in the open tail)`)
