// The faces found so far, for the preview that plays while the faces are searched for (lib/partial.ts, the tracker's `loose` mode): at any point of a run, every frame the
// preview may show (older than the open tail) has at least the blur the finished detection gives it - the final track's box is inside a provisional box there - with
// the same tracker, on random scenes (faces moving, dropping out, weak and strong, false alarms, cuts, any frame rate, sensitivity and extra detections); the open
// tail is long enough for every way a later detection can change a frame (a gap bridged, two tracks joined, a weak one absorbed, an end held, the smoothing); a pool that answers
// out of order is held back to its oldest open frame; the result's own tracks are what the tracker gives (the preview never changes them). Pure: no browser.
// Run: node tests/partialtracks.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const T = await import('./src/lib/tracker.ts')
const P = await import('./src/lib/partial.ts')
const S = await import('./src/lib/sensitivity.ts')
const G = await import('./src/gen/detect.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const det = (cx, cy, w, h, score, verify = 0) => ({ cx, cy, w, h, score, verify })
let seed = 7
const rnd = () => ((seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648)

// The open tail covers each way a later detection reaches back.
const need = Math.max(G.TRACK_MAX_GAP_S, G.TRACK_LINK_GAP_S, G.TRACK_ABSORB_GAP_S, G.TRACK_EXTEND_S, 3 * G.TRACK_SIGMA_POS_S, 3 * G.TRACK_SIGMA_SIZE_S)





const boxOf = (t, f) => { const k = f - t.first; return k < 0 || k * 4 >= t.boxes.length ? null : [t.boxes[k * 4], t.boxes[k * 4 + 1], t.boxes[k * 4 + 2], t.boxes[k * 4 + 3]] }
// The final box's centre is inside the provisional box grown by 15% of the final's size (the smoothing's tail differs by a little, never by a face).
const covers = (prov, f, b) => prov.some((t) => { const p = boxOf(t, f); if (!p) return false; const m = 0.15 * Math.max(b[2], b[3]); return Math.abs(p[0] - b[0]) <= p[2] / 2 + m && Math.abs(p[1] - b[1]) <= p[3] / 2 + m && p[2] >= 0.5 * b[2] && p[3] >= 0.5 * b[3] })

let checked = 0, scenes = 0, tails = 0
for (let sc = 0; sc < 300; sc++) {
  const fps = [12, 24, 25, 30, 60][Math.floor(rnd() * 5)]
  const n = Math.round(fps * (6 + rnd() * 8))
  const aspect = rnd() < 0.5 ? 1 : 16 / 9
  const times = Float64Array.from({ length: n }, (_, i) => i / fps)
  const dets = new Map(), extra = new Map()
  const sens = [0, 0, 0.3, 1][Math.floor(rnd() * 4)]
  const sensitive = rnd() < 0.25
  const stride = Math.max(1, Math.round(fps / (8 + rnd() * 8)))
  const cuts = []
  for (let c = Math.floor(rnd() * 3); c > 0; c--) cuts.push(1 + Math.floor(rnd() * (n - 2)))
  for (let f = 0; f < n; f += stride) dets.set(f, [])
  const nf = 1 + Math.floor(rnd() * 4)
  for (let q = 0; q < nf; q++) {
    const a = Math.floor(rnd() * n * 0.7), b = Math.min(n - 1, a + 6 + Math.floor(rnd() * n * 0.6))
    const x0 = 0.1 + rnd() * 0.8, y0 = 0.1 + rnd() * 0.8, vx = (rnd() - 0.5) * (rnd() < 0.5 ? 0.003 : 0.02) * 12 / fps, vy = (rnd() - 0.5) * 0.01 * 12 / fps, w = 0.03 + rnd() * 0.1, mean = 0.2 + rnd() * 0.75, drop = rnd() * 0.5
    // A stretch with no detection at all (0.4 to 1.4 s: a face behind something, a detector dropout), in half of the faces.
    const gapAt = a + Math.floor(rnd() * (b - a)), gapLen = Math.round(fps * (0.4 + rnd())), gapOn = rnd() < 0.5
    for (let f = a; f <= b; f++) {
      if (f % stride) continue
      if (gapOn && f >= gapAt && f < gapAt + gapLen) continue
      if (rnd() < drop * (Math.sin(f / 9) > 0.6 ? 1 : 0.1)) continue
      const sc2 = Math.min(1, Math.max(0, mean + (rnd() - 0.5) * 0.4)), v = Math.min(1, Math.max(0, sc2 + (rnd() - 0.5) * 0.3))
      const d = det(x0 + vx * (f - a) + (rnd() - 0.5) * 0.004, y0 + vy * (f - a), w, w, sc2, v)
      if (sc2 >= 0.4) dets.get(f).push(d)
      else if (sc2 >= S.MOST.cut) extra.set(f, [...(extra.get(f) ?? []), d])
    }
  }
  for (let c = Math.floor(rnd() * 15); c > 0; c--) { const f = stride * Math.floor(rnd() * n / stride); dets.get(f)?.push(det(rnd(), rnd(), 0.04, 0.04, 0.4 + rnd() * 0.3, rnd() * 0.6)) }
  // The finished detection: the tracker as the worker calls it (with the extras of a sensitivity or extended detection added as it does, by their own thresholds).
  const useExtra = (sens > 0 || sensitive) && extra.size > 0
  const thr = S.thresholds(sens)
  const all = new Map(dets)
  if (useExtra) for (const [i, e] of extra) { const more = e.filter((d) => d.score >= thr.cut); if (more.length) all.set(i, [...(all.get(i) ?? []), ...more]) }
  // (The frame rate the worker tracks with: the median of the frame gaps, as the finished detection takes it.)
  const tfps = P.trackFps(times, n, fps)
  const finalT = T.track(n, all, cuts, tfps, aspect, sensitive, thr)
  scenes++
  // The tracker's own result is not changed by the preview's existence (a non-loose call gives the same tracks as before).
  if (JSON.stringify(finalT) !== JSON.stringify(T.track(n, all, cuts, tfps, aspect, sensitive, thr, false))) fail('the loose flag changes the default call')
  // Six frontiers at random, and (in the first 60 scenes) every second frame of the run: the frontier in a gap, just after one, at a track's end, wherever it is.
  const fronts = Array.from({ length: 6 }, () => Math.floor(n * (0.15 + 0.85 * rnd())) - 1)
  if (sc < 60) for (let f = 4; f < n; f += 2) fronts.push(f)
  for (const frontier of fronts) {
    const p = P.partialTracks({ times, dets, extra: useExtra ? extra : undefined, cuts, frontier, aspect, sensitive, sensitivity: useExtra ? sens : sens, nominal: fps })
    if (!p) continue
    if (p.times.length !== frontier + 1) fail('the times are not the frames so far')
    if (!(Math.abs(p.until - (times[frontier] - T.OPEN_TAIL_S)) < 1e-9)) fail('until is not the newest frame less the open tail')
    for (const t of finalT) {
      for (let f = t.first; f < t.first + t.boxes.length / 4; f++) {
        if (times[f] > p.until) { tails++; continue }
        checked++
        if (!covers(p.tracks, f, boxOf(t, f))) fail('frame ' + f + ' of ' + n + ' (frontier ' + frontier + ', ' + fps + ' fps, track ' + t.id + ', sens ' + sens + ', sensitive ' + sensitive + ', scene ' + sc + '): the finished blur is not inside the provisional one')
      }
    }
    // A frame after until is never offered.
    if (P.frameFinal(p, p.until + 1e-3) || !P.frameFinal(p, p.until) || P.frameFinal(null, 0)) fail('frameFinal')
  }
}
if (checked < 20000 || tails < 500) fail('the scenes checked too little: ' + checked + ' frames, ' + tails + ' in the open tail')
// Nothing yet: no preview of one frame.
if (P.partialTracks({ times: [0], dets: new Map(), cuts: [], frontier: 0, aspect: 1, sensitive: false, sensitivity: 0, nominal: 30 }) !== null) fail('a preview of one frame')
console.log(JSON.stringify({ ok: true, scenes, checked, tails }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log(`partialtracks: ok (${r.scenes} scenes, ${r.checked} frames checked, ${r.tails} in the open tail)`)
