// Holes in the blur: the tracker bridges a face lost for a moment, never over a hard cut, out through the edge or into another
// face; the notice's suspected holes; and the cut detector not taking a stage's lights for a cut. Vectors:
// shared/vectors/tracker/holes.json (the app's HolesTest and iOS read them too). Pure: no browser.
// Run: node tests/holes.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const T = await import('./src/lib/tracker.ts')
const H = await import('./src/lib/holes.ts')
const C = await import('./src/lib/cuts.ts')
const fs = await import('node:fs')
const V = JSON.parse(fs.readFileSync('../shared/vectors/tracker/holes.json', 'utf8'))
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }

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
  const tracks = T.track(c.n, dets, c.cuts, c.fps, c.aspect, false)
  if (tracks.length !== c.tracks) fail(c.name + ': ' + tracks.length + ' blurs, wanted ' + c.tracks + ' ' + JSON.stringify(tracks.map((t) => [t.first, t.boxes.length / 4])))
  // Every frame with a detection is inside a blur, whatever was joined.
  for (const [i, l] of dets) for (const d of l) {
    if (!tracks.some((t) => { const k = i - t.first; return k >= 0 && k * 4 < t.boxes.length && Math.abs(t.boxes[k * 4] - d.cx) < t.boxes[k * 4 + 2] / 2 && Math.abs(t.boxes[k * 4 + 1] - d.cy) < t.boxes[k * 4 + 3] / 2 })) fail(c.name + ': a detected face is not blurred at frame ' + i)
  }
  if (c.cuts.length && tracks.some((t) => c.cuts.some((q) => t.first < q && t.first + t.boxes.length / 4 > q))) fail(c.name + ': a blur crosses a cut')
}
// In a bridged hole the blur is larger than the face, at its ends it is the face's size.
{
  const c = V.bridge[0]
  const [t] = T.track(c.n, detsOf(c.faces), c.cuts, c.fps, c.aspect, false)
  const w = (f) => t.boxes[(f - t.first) * 4 + 2]
  if (!(w(82) > c.faces[0].w * 1.3 && w(82) <= c.faces[0].w * 2.01)) fail('the blur in a hole grows: ' + w(82))
  if (Math.abs(w(30) - c.faces[0].w) > 1e-4 || Math.abs(w(150) - c.faces[0].w) > 1e-4) fail('the blur outside the hole is the face\\'s size')
}
for (const c of V.holes) {
  const tracks = c.tracks.map((t) => {
    const boxes = new Float32Array(t.count * 4)
    for (let k = 0; k < t.count; k++) for (let j = 0; j < 4; j++) boxes[k * 4 + j] = t.from[j] + (t.to[j] - t.from[j]) * k / Math.max(1, t.count - 1)
    return { first: t.first, boxes, manual: !!t.manual }
  })
  const got = H.holes(tracks, c.cuts, c.fps, c.aspect)
  if (JSON.stringify(got) !== JSON.stringify(c.expect)) fail('holes, ' + c.name + ': ' + JSON.stringify(got))
}

// ---- hard cuts: a change of light is not one, a change of picture is
{
  // Pictures on the detector's 64x36 gray frame.
  const pic = (f) => Float32Array.from({ length: 64 * 36 }, (_, i) => f(i % 64, Math.floor(i / 64)))
  const stage = pic((x, y) => (x > 20 && x < 40 && y > 8 ? 120 : 20 + ((x * 7 + y * 3) % 9)))
  const lit = stage.map((v) => Math.min(255, v * 1.6 + 60))
  const other = pic((x, y) => (y < 16 ? 220 - x * 1.5 : 30 + x))
  const black = pic(() => 0), white = pic(() => 200)
  const cuts = (frames) => { const d = new C.CutDetector(); return frames.map((f, i) => [d.isCutGray(f), i]).filter((v) => v[0]).map((v) => v[1]).join() }
  if (cuts([stage, stage, lit, stage, lit]) !== '') fail('a stage light is taken for a cut: ' + cuts([stage, stage, lit, stage, lit]))
  if (cuts([stage, stage, other, other]) !== '2') fail('a change of picture is not a cut: ' + cuts([stage, stage, other, other]))
  if (cuts([black, black, white]) !== '2') fail('flat black to flat white is not a cut')
}
console.log(JSON.stringify({ ok: V.bridge.length + V.holes.length }))
`
const out = execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..'), encoding: 'utf8' })
const r = JSON.parse(out.trim().split('\n').pop())
if (r.fail) { console.error('FAIL: ' + r.fail); process.exit(1) }
console.log('holes: ' + r.ok + ' cases ok')
