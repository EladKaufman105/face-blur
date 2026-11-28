// Fast detection, the hybrid (YuNet at the frame's full size on every n-th frame, 15 a second, threshold 0.3, plus the fused pass at
// 2.5 a second, both into one tracker): the rates and strides (whole frames: ceil(fps / rate), reduced when larger than the target's),
// the stream's pace (reduced when the device can't hold the target, never silent), the stream's scoring, the merge of the two streams on
// a frame both ran on, and the tracks the tracker makes from the two (a face only the stream sees is kept; the old Fast at 5 a second
// fused would lose it). The shared values are the app's (DetectTuning.ynCadence...; the JVM test DetectModesTest checks the same cases).
// Pure: no browser. Run: node tests/hybrid.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const H = await import('./src/lib/hybrid.ts')
const F = await import('./src/lib/fusion.ts')
const G = await import('./src/gen/detect.ts')
const T = await import('./src/lib/tracker.ts')
const P = await import('./src/lib/pace.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const near = (a, b, e = 1e-6) => Math.abs(a - b) <= e
const det = (cx, cy, w, h, score, verify = 0) => ({ cx, cy, w, h, score, verify })

// ---- the shared values
if (G.HYBRID_YUNET_RATE !== 15 || G.HYBRID_FUSED_RATE !== 2.5 || G.HYBRID_YUNET_THRESHOLD !== 0.3 || G.FAST_RATE !== 5) fail('the hybrid constants')
if (F.HYBRID_YUNET_THRESHOLD !== 0.3 || H.HYBRID_YUNET_RATE !== 15 || H.HYBRID_FUSED_RATE !== 2.5) fail('the constants are re-exported')

// ---- strides: the target is every round(fps / 15)-th frame; a real rate is ceil(fps / rate) whole frames
const base = { 8: 1, 12: 1, 15: 1, 20: 1, 23.976: 2, 24: 2, 25: 2, 29.97: 2, 30: 2, 48: 3, 50: 3, 59.94: 4, 60: 4, 120: 8 }
for (const [fps, b] of Object.entries(base)) {
  if (H.baseStride(Number(fps)) !== b) fail('baseStride ' + fps + ' = ' + H.baseStride(Number(fps)) + ', not ' + b)
  if (H.streamReduced(Number(fps), b)) fail('the target stride is reduced at ' + fps)
  if (!H.streamReduced(Number(fps), b + 1)) fail('a larger stride is not reduced at ' + fps)
}
// ceil, not round: 50 fps at 15 a second is 3.33 frames, so every 4th frame (12.5 a second), which is more than the target's stride 3: reduced.
if (H.strideFor(30, 15) !== 2 || H.strideFor(30, 10) !== 3 || H.strideFor(30, 14) !== 3 || H.strideFor(50, 15) !== 4 || H.strideFor(24, 15) !== 2 || H.strideFor(12, 15) !== 1 || H.strideFor(30, 100) !== 1) fail('strideFor')
if (!H.streamReduced(50, H.strideFor(50, 15))) fail('50 fps at ceil(fps / 15) is a larger stride than the target and must read reduced')
if (!near(H.strideRate(30, 2), 15) || !near(H.strideRate(24, 2), 12) || !near(H.strideRate(50, 3), 50 / 3)) fail('strideRate')
// A stride never gives more than the rate asked for.
for (const fps of [12, 24, 25, 29.97, 30, 50, 60]) for (const rate of [2.5, 5, 8, 10, 15]) if (H.strideRate(fps, H.strideFor(fps, rate)) > Math.max(rate, fps) + 1e-9 || (rate < fps && H.strideRate(fps, H.strideFor(fps, rate)) > rate + 1e-9)) fail('a stride gave more than ' + rate + ' at ' + fps)
// The fused pass: 2.5 a second beside the stream, the old 5 without it.
if (H.fusedRate(true) !== 2.5 || H.fusedRate(false) !== 5) fail('fusedRate')
// A stream whose real rate is under the old Fast's 5 a second sends the fused pass back to 5 (never weaker than the old Fast); at 5 or more it stays at 2.5.
if (H.fusedRate(true, 4.9) !== 5 || H.fusedRate(true, 5) !== 2.5 || H.fusedRate(true, 15) !== 2.5 || H.fusedRate(false, 15) !== 5) fail('fusedRate follows the real rate of the stream')
// With the stride: 30 fps, a stride of 7 is 4.3 a second, a stride of 6 is 5.
if (H.fusedRate(true, 4, 4) !== 2.5 || H.fusedRate(true, 2, 4) !== 5) fail('fusedRate: a video under 5 fps whose stream keeps up keeps 2.5')
if (H.fusedRate(true, H.strideRate(30, 7)) !== 5 || H.fusedRate(true, H.strideRate(30, 6)) !== 2.5) fail('fusedRate at strides')
if (H.baseStride(30, H.fusedRate(true)) !== 12 || H.baseStride(30, H.fusedRate(false)) !== 6) fail('the fused pass strides')

// ---- which frames the stream runs on: every stride-th, and every frame the fused pass runs on
{
  const idx = Array.from({ length: 12 }, (_, i) => i)
  if (idx.filter((i) => H.streamFrame(i, 2, false)).join() !== '0,2,4,6,8,10') fail('streamFrame stride 2')
  if (idx.filter((i) => H.streamFrame(i, 3, i === 5)).join() !== '0,3,5,6,9') fail('streamFrame with a fused frame')
  if (idx.filter((i) => H.streamFrame(i, 0, false)).length !== 12) fail('a stride under 1 is every frame')
}

// ---- the stream's pace: reduced when the device can't hold the target, never silently; it recovers with room to spare
{
  // (A slow window must repeat before the stride rises: H.SLOW_WINDOWS in a row.)
  const run = (fps, ms, lanes = 1) => { const p = new H.StreamPace(fps); for (let k = 0; k < H.SLOW_WINDOWS; k++) p.step(ms, lanes); return p }
  for (const fps of [12, 24, 30, 50, 60]) {
    const fast = run(fps, 5)
    if (fast.stride !== H.baseStride(fps) || fast.reduced) fail('a fast device was reduced at ' + fps)
  }
  // 30 fps: the target is 15 a second, so a run may take up to 66 ms.
  if (run(30, 60).reduced || !run(30, 80).reduced) fail('the 15 a second line at 30 fps')
  let p = run(30, 200)
  if (p.stride !== 6 || !p.reduced) fail('200 ms a run at 30 fps: ' + p.stride)
  p = run(30, 1000)
  if (p.stride !== 30 || !p.reduced) fail('a second a run: ' + p.stride)
  // One slow window alone changes nothing (a busy core for a moment); a fast one in between starts the count over.
  p = new H.StreamPace(30)
  p.step(200)
  if (p.reduced || p.stride !== 2) fail('one slow window raised the stride')
  p.step(20); p.step(200)
  if (p.reduced) fail('slow windows not in a row raised the stride')
  p.step(200)
  if (!p.reduced) fail('slow windows in a row did not raise the stride')
  // Two runtimes double the capacity.
  if (run(30, 120, 2).reduced || !run(30, 140, 2).reduced) fail('lanes')
  // Back to the target only with 15% to spare: 66 ms is exactly at the line (not back), 55 ms is.
  p = run(30, 200)
  p.step(66, 1)
  if (!p.reduced) fail('back to the target at the line')
  p.step(55, 1)
  if (p.reduced || p.stride !== 2) fail('not back to the target with room: ' + p.stride)
  // The frame rate measured later: a reduced stride never goes under the new target; an unreduced one follows it.
  p = new H.StreamPace(30)
  p.setFps(60)
  if (p.stride !== 4 || p.reduced) fail('the stride follows a measured 60 fps')
  p = run(30, 200)
  p.setFps(24)
  if (p.stride < 5 || !p.reduced) fail('a reduced stride stayed reduced at 24 fps: ' + p.stride)
  // A stream that is reduced never reads the target as met.
  if (!run(30, 200).reduced || !run(50, 100).reduced) fail('reduced when the target is missed')
  // The timer: the first runs (warm-up) don't count; a window's mean.
  const tm = new H.StreamTimer(3)
  const out = []
  for (const ms of [900, 900, 900, 10, 20, 30, 40, 50, 60, 5, 5, 5, 5, 5, 5]) out.push(tm.add(ms))
  if (out.filter((v) => v !== null).join() !== '35,5') fail('the timer: ' + out.join())
  // A window's median: a spike doesn't move it.
  const tm2 = new H.StreamTimer(0)
  const o2 = [10, 10, 900, 10, 10, 10].map((ms) => tm2.add(ms))
  if (o2[5] !== 10) fail('the timer is a median: ' + o2.join())
}

// ---- the stream's scoring: the threshold maps to the tracker's cut, 1 to 1, in between linearly
{
  const cut = G.DEFAULT_CUT
  if (!near(F.hybridScore(0.3), cut) || !near(F.hybridScore(1), 1) || !(F.hybridScore(0.5) > F.hybridScore(0.4))) fail('hybridScore')
  if (!near(F.hybridScore(0.65), cut + (1 - cut) / 2)) fail('hybridScore is linear')
  // The lowest stream face is a detection to the tracker (from the cut), and starts a track a little above the threshold.
  if (F.hybridScore(0.3) < T.DET_THRESHOLD - 1e-9) fail('the lowest stream face is under the tracker\\'s cut')
  if (F.hybridScore(0.3) >= 0.45 || F.hybridScore(0.32) < 0.4) fail('birth line')
  if (F.hybridScore(0.2) < 0 || F.hybridScore(2) > 1) fail('clamped')
  const raw = [det(0.5, 0.5, 0.1, 0.1, 0.8, 0.9)]
  const s = F.streamDets(raw)
  if (s[0].verify !== 0 || !near(s[0].score, F.hybridScore(0.8)) || raw[0].score !== 0.8 || raw[0].verify !== 0.9) fail('streamDets: no re-check, new objects')
}

// ---- the merge of the two streams on a frame both ran on
{
  const a = det(0.3, 0.3, 0.1, 0.1, 0.7, 0.8), b = det(0.7, 0.7, 0.1, 0.1, 0.5, 0)
  const same = det(0.302, 0.3, 0.1, 0.1, 0.9, 0)   // the stream's box on the fused pass's face: the higher score wins, the re-check stays
  const fused = [a, b], yn = [same, det(0.5, 0.8, 0.1, 0.1, 0.45, 0)]
  const before = JSON.stringify([fused, yn])
  const m = F.mergeStreams(fused, yn)
  if (JSON.stringify([fused, yn]) !== before) fail('mergeStreams changed its input')
  if (m.length !== 3) fail('merge: one box per face: ' + m.length)
  const f = m.find((d) => Math.abs(d.cx - 0.3) < 0.01)
  if (!near(f.score, 0.9) || !near(f.verify, 0.8)) fail('merge: the best score, the re-check kept: ' + JSON.stringify(f))
  if (!m.find((d) => d.cx === 0.7) || !m.find((d) => d.cx === 0.5)) fail('merge: a face only one stream found is kept')
  // A tie goes to the fused pass's face (its re-check stays).
  const t = F.mergeStreams([det(0.4, 0.4, 0.1, 0.1, 0.6, 0.7)], [det(0.4, 0.4, 0.1, 0.1, 0.6, 0)])
  if (t.length !== 1 || t[0].verify !== 0.7) fail('merge: a tie')
  if (F.mergeStreams([], []).length !== 0 || F.mergeStreams([a], []).length !== 1 || F.mergeStreams([], [a]).length !== 1) fail('merge: empty sides')
  // No face lost: every input face is covered by an output face (IoU over the NMS line) and no output is invented.
  let seed = 7
  const rnd = () => (seed = (seed * 1664525 + 1013904223) % 4294967296) / 4294967296
  for (let k = 0; k < 300; k++) {
    const mk = () => Array.from({ length: Math.floor(rnd() * 6) }, () => det(0.1 + rnd() * 0.8, 0.1 + rnd() * 0.8, 0.04 + rnd() * 0.1, 0.04 + rnd() * 0.1, 0.4 + rnd() * 0.6, rnd() < 0.3 ? rnd() : 0))
    const x = mk(), y = mk(), o = F.mergeStreams(x, y)
    for (const d of [...x, ...y]) if (!o.some((q) => F.iou(q, d) >= G.FUSE_NMS - 1e-9 && q.score >= d.score - 1e-9)) fail('merge lost a face')
    for (const q of o) if (![...x, ...y].some((d) => d.cx === q.cx && d.cy === q.cy)) fail('merge invented a box')
    for (let i = 0; i < o.length; i++) for (let j = i + 1; j < o.length; j++) if (F.iou(o[i], o[j]) >= G.FUSE_NMS) fail('merge left two boxes on one face')
  }
}

// ---- the tracks: a face only the YuNet stream sees (RetinaFace misses it) is kept by the hybrid; the old Fast (fused at 5 a second) loses it
{
  const fps = 30, n = 4 * fps, aspect = 9 / 16
  const at = (i) => ({ cx: 0.3 + 0.1 * (i / n), cy: 0.5, w: 0.06, h: 0.1 })
  // Stream: every 2nd frame, YuNet's own score 0.55 (a small face). Old Fast: the fused pass's list holds a YuNet-only face only from 0.6 (x 0.85).
  const hybrid = new Map(), old = new Map()
  for (let i = 0; i < n; i += H.baseStride(fps)) hybrid.set(i, F.streamDets([{ ...at(i), score: 0.55, verify: 0 }]))
  for (let i = 0; i < n; i += H.baseStride(fps, 5)) old.set(i, F.fuse([], [{ ...at(i), score: 0.55, verify: 0 }]))
  const th = T.track(n, hybrid, [], fps, aspect, false), to = T.track(n, old, [], fps, aspect, false)
  if (th.length !== 1) fail('the hybrid kept ' + th.length + ' tracks of a face only the stream sees')
  if (to.length !== 0) fail('the old Fast kept a face YuNet alone saw at 0.55 (the test no longer shows the gain)')
  if (th[0].first > 4 || th[0].boxes.length / 4 < n - 12) fail('the track is short: first ' + th[0].first + ', frames ' + th[0].boxes.length / 4)
  // Both streams on a frame: merged, and the track is the same face (one track, not two).
  const both = new Map(hybrid)
  for (let i = 0; i < n; i += H.baseStride(fps, H.HYBRID_FUSED_RATE)) both.set(i, F.mergeStreams([{ ...at(i), w: 0.062, score: 0.9, verify: 0.9 }], both.get(i) ?? []))
  const tb = T.track(n, both, [], fps, aspect, false)
  if (tb.length !== 1) fail('both streams made ' + tb.length + ' tracks of one face')
  // A weak stream face (YuNet 0.31: mapped to just over the cut) alone is no track: stray single boxes are not kept.
  const weak = new Map()
  for (let i = 0; i < n; i += 2) weak.set(i, F.streamDets([{ ...at(i), score: 0.31, verify: 0 }]))
  if (T.track(n, weak, [], fps, aspect, false).length !== 0) fail('a face YuNet is barely sure of became a track on its own')
  // A single frame's box is no track.
  const one = new Map([[10, F.streamDets([{ ...at(10), score: 0.99, verify: 0 }])]])
  if (T.track(n, one, [], fps, aspect, false).length !== 0) fail('one frame made a track')
  // The cadence is the pace's: at 30 fps the stream gives 15 a second, the fused pass 2.5.
  if (hybrid.size !== 60 || both.size !== 60) fail('the stream detects on ' + hybrid.size + ' of ' + n + ' frames')
}
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('hybrid: ok')
