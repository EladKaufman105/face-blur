// Extended detection's tiled fine pass, the pure parts (no browser): the plan (every pixel of the frame in a tile at the frame's own size, none over 640 px, a seam
// overlap, nothing when the fine pass already runs the frame at its own size), the flat tiles, the mapping of a tile's faces back to the frame (a box on a seam dropped,
// one on the frame's edge kept), and the privacy floor: the tiles only ever ADD detections (the default detection's boxes are never changed, moved, shrunk or removed).
// Run: node tests/tiles.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const T = await import('./src/lib/tiles.ts')
const S = await import('./src/lib/sensitivity.ts')
const F = await import('./src/lib/fusion.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const near = (a, b, e = 1e-9) => Math.abs(a - b) <= e
const det = (cx, cy, w, h, score, verify = 0) => ({ cx, cy, w, h, score, verify })

// ---- the constants: YuNet's input side, the overlap, and where Extended decodes
if (T.TILE_SIDE !== F.YUNET_SIDE || T.TILE_SIDE !== 640) fail('the tiles are not as big as YuNet\\'s input')
if (T.TILE_OVERLAP !== 0.15 || T.TILE_DECODE_SIDE !== 1920) fail('the constants')

// ---- the plan
// A frame the fine pass already runs at its own size (up to 5% over, as FaceDetector.detect): no tiles.
for (const [w, h, side] of [[544, 960, 960], [1280, 720, 1280], [1008, 576, 960], [640, 360, 960], [720, 1280, 1280]]) if (T.tilePlan(w, h, side).length !== 0) fail('tiles for a frame the fine pass runs whole: ' + [w, h, side])
// The bug's frame: 1080 x 1920, the fine pass at 960 (CPU) or 1280 (GPU): 2 x 4 tiles of at most 640 px, the frame's own size.
for (const side of [960, 1280, 640]) {
  const p = T.tilePlan(1080, 1920, side)
  if (p.length !== 8) fail('1080 x 1920 is not 8 tiles at ' + side + ': ' + p.length)
  if (p.some((t) => t.w > 640 || t.h > 640 || t.w % 32 || t.h % 32)) fail('a tile over 640 px or not a multiple of 32')
}
// Every pixel of the frame is in a tile (and each tile starts inside the frame), with overlap on every seam, for a hundred sizes.
let seed = 7
const rnd = (n) => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed % n }
const sizes = [[1080, 1920], [1920, 1080], [3840, 2160], [1280, 720], [720, 1280], [2160, 3840], [1000, 700]]
for (let i = 0; i < 100; i++) sizes.push([64 + rnd(2400), 64 + rnd(2400)])
for (const [w, h] of sizes) {
  const p = T.tilePlan(w, h, 960)
  if (Math.max(w, h) <= 960 * 1.05) { if (p.length) fail('tiles for a small frame ' + w + 'x' + h); continue }
  if (!p.length) fail('no tiles for ' + w + 'x' + h)
  if (p.some((t) => t.w > 640 || t.h > 640 || t.x < 0 || t.y < 0 || t.x >= w || t.y >= h)) fail('a bad tile in ' + w + 'x' + h)
  const covered = new Uint8Array(w * h)
  for (const t of p) for (let y = t.y; y < Math.min(h, t.y + t.h); y++) covered.fill(1, y * w + t.x, y * w + Math.min(w, t.x + t.w))
  if (covered.includes(0)) fail('a pixel of ' + w + 'x' + h + ' is in no tile')
  // Neighbours overlap by at least a tenth of a tile along each axis that is split.
  const xs = [...new Set(p.map((t) => t.x))].sort((a, b) => a - b), ys = [...new Set(p.map((t) => t.y))].sort((a, b) => a - b)
  const tw = Math.max(...p.map((t) => t.w)), th = Math.max(...p.map((t) => t.h))
  for (let k = 1; k < xs.length; k++) if (xs[k - 1] + tw - xs[k] < 0.1 * Math.min(tw, w) - 32) fail('no overlap on a vertical seam in ' + w + 'x' + h)
  for (let k = 1; k < ys.length; k++) if (ys[k - 1] + th - ys[k] < 0.1 * Math.min(th, h) - 32) fail('no overlap on a horizontal seam in ' + w + 'x' + h)
}
// A face of 40 px anywhere in the frame is whole in some tile (the overlap is wider than it).
for (const [w, h] of [[1080, 1920], [1920, 1080], [3840, 2160]]) {
  const p = T.tilePlan(w, h, 960)
  for (let n = 0; n < 400; n++) {
    const x = rnd(w - 40), y = rnd(h - 40)
    if (!p.some((t) => x >= t.x && y >= t.y && x + 40 <= Math.min(w, t.x + t.w) && y + 40 <= Math.min(h, t.y + t.h))) fail('a 40 px face at ' + x + ',' + y + ' is cut by every tile of ' + w + 'x' + h)
  }
}

// ---- flat tiles (letterbox bars, padding, a plain wall) have no face
if (!T.isFlat(0, 0) || !T.isFlat(16, 20) || !T.isFlat(120, 127) || T.isFlat(0, 40) || T.isFlat(100, 200)) fail('isFlat')

// ---- a tile's faces back in the frame
{
  // A tile at (320, 640), 640 x 640, in a 1080 x 1920 frame; a face in its middle.
  const t = { x: 320, y: 640, w: 640, h: 640 }, real = { w: 640, h: 640 }
  const m = T.tileDets([det(0.5, 0.5, 0.05, 0.05, 0.7, 0.2)], t, real, 1080, 1920)
  if (m.length !== 1 || !near(m[0].cx, (320 + 320) / 1080) || !near(m[0].cy, (640 + 320) / 1920) || !near(m[0].w, 32 / 1080) || !near(m[0].h, 32 / 1920) || m[0].score !== 0.7 || m[0].verify !== 0.2) fail('the mapping: ' + JSON.stringify(m))
  // A box that touches a seam (the left side of a tile that has a neighbour) is dropped; the same box on the frame's edge is kept.
  const seam = det(0.01, 0.5, 0.04, 0.05, 0.9)
  if (T.tileDets([seam], t, real, 1080, 1920).length !== 0) fail('a box on a seam is kept')
  if (T.tileDets([seam], { ...t, x: 0 }, real, 1080, 1920).length !== 1) fail('a box on the frame\\'s edge is dropped')
  // The right and bottom seams too; the last tile's right side is the frame's edge (its canvas is wider than the frame).
  if (T.tileDets([det(0.99, 0.5, 0.04, 0.05, 0.9)], t, real, 1080, 1920).length !== 0) fail('the right seam')
  if (T.tileDets([det(0.5, 0.99, 0.04, 0.04, 0.9)], t, real, 1080, 1920).length !== 0) fail('the bottom seam')
  if (T.tileDets([det(0.99, 0.5, 0.04, 0.05, 0.9)], { x: 480, y: 640, w: 640, h: 640 }, { w: 600, h: 640 }, 1080, 1920).length !== 1) fail('the frame\\'s right edge')
}

// ---- the privacy floor: the tiles only add
{
  const kept = [det(0.3, 0.3, 0.1, 0.1, 0.9, 0.9), det(0.6, 0.6, 0.08, 0.08, 0.45, 0.1), det(0.4, 0.9, 0.03, 0.03, 0.42)]
  const before = JSON.stringify(kept)
  const seen = [det(0.1, 0.1, 0.03, 0.03, 0.5)]
  const found = [
    det(0.31, 0.3, 0.09, 0.1, 0.8),    // overlaps a default face that is surer of it (0.9): not extra
    det(0.6, 0.6, 0.08, 0.08, 0.44),   // the same face as the 0.45 default one, a hair weaker: not extra
    det(0.8, 0.2, 0.02, 0.03, 0.6),    // a new small face
    det(0.805, 0.2, 0.02, 0.03, 0.5),  // the same new face again (two tiles): once
    det(0.2, 0.8, 0.02, 0.03, 0.35),   // under the cut
    det(0.1, 0.1, 0.03, 0.03, 0.3),    // the pool has it, surer, and it is under the cut anyway
    det(0.4, 0.9, 0.03, 0.03, 0.9),    // the same face as a weak default one (0.42): the tile's stronger detection is extra, beside it
    det(0.1, 0.1, 0.03, 0.03, 0.95),   // the pool's weaker detection (0.5) of this face does not hide the tile's 0.95: extra
  ]
  const x = T.tileExtras(kept, seen, found, 0.4, S.SAME_FACE_IOU)
  if (JSON.stringify(kept) !== before) fail('the default detections were changed')
  const key = (e) => e.cx + ',' + e.cy + ',' + e.score
  const got = x.map(key).sort().join(' ')
  const want = [det(0.4, 0.9, 0.03, 0.03, 0.9), det(0.1, 0.1, 0.03, 0.03, 0.95), det(0.8, 0.2, 0.02, 0.03, 0.6)].map(key).sort().join(' ')
  if (got !== want) fail('the extras: ' + JSON.stringify(x))
  // The bug: a default 0.42 box and the same face from a tile at 0.9: the tile's is an extra (the track needs its score), the default box stays as it is.
  const weak = [det(0.5, 0.5, 0.03, 0.03, 0.42)]
  const w = T.tileExtras(weak, [], [det(0.5, 0.5, 0.03, 0.03, 0.9)], 0.4, S.SAME_FACE_IOU)
  if (w.length !== 1 || w[0].score !== 0.9 || weak.length !== 1 || weak[0].score !== 0.42) fail('a weak default box hides the tile strong one')
  // A lower cut (a higher sensitivity) keeps every extra a higher one has, and may add.
  const lo = T.tileExtras(kept, seen, found, 0.3, S.SAME_FACE_IOU)
  if (lo.length < x.length || !x.every((e) => lo.some((l) => l.cx === e.cx && l.cy === e.cy && l.w === e.w))) fail('a lower cut lost an extra')
  // No two extras are one face.
  for (const e of lo) if (lo.some((o) => o !== e && F.iou(o, e) > S.SAME_FACE_IOU)) fail('two extras are one face')
}

// ---- the tiles' time is extra work: it never changes the pace (the Pacer's windows are the same with it as without)
{
  const P = await import('./src/lib/pace.ts')
  const plain = new P.Pacer(3), tiled = new P.Pacer(3)
  let a = null, b = null
  for (let i = 0; i < 12; i++) {
    const ms = 900 + (i % 3) * 20, tile = 4000 + i * 50
    a = plain.add({ ms, rfMs: 800, fineMs: 700 }) ?? a
    b = tiled.add({ ms: ms + tile, rfMs: 800, fineMs: 700, extraMs: tile }) ?? b
  }
  if (!a || JSON.stringify(a) !== JSON.stringify(b)) fail('the tile time changed the pace: ' + JSON.stringify([a, b]))
}
// ---- Extended on a clip that fits the decode side (no second decode, tiles or none): a slow device is lowered exactly as develop's pace lowers it
{
  const P = await import('./src/lib/pace.ts')
  const plain = new P.Pacer(3), ext = new P.Pacer(3)
  let a = null, b = null
  for (let i = 0; i < 12; i++) {
    const ms = 2600 + (i % 3) * 30, tile = 3000
    a = plain.add({ ms, rfMs: 2200, fineMs: 2000 }) ?? a
    b = ext.add({ ms: ms + tile, rfMs: 2200, fineMs: 2000, extraMs: tile }) ?? b
  }
  if (!a || !b) fail('no window')
  const inp = (w) => ({ ...w, workers: 1, maxRate: 15, side: 960, startSide: 960, rate: 15, gpu: false, frameSide: 960, frameRate: 30, nominal: 30 })
  const pa = P.pace(inp(a)), pb = P.pace(inp(b))
  if (JSON.stringify(pa) !== JSON.stringify(pb)) fail('Extended paced differently: ' + JSON.stringify([pa, pb]))
  if (!(pa.side < 960 || pa.rate < 15)) fail('a slow device was not lowered: ' + JSON.stringify(pa))
}
// ---- the wiring of the pace and the tiles (the analysis worker uses these): a window the pace lowers anything on ends the tiles; one it leaves alone doesn't;
// the default detection's wait for YuNet that the tiles hide stays in the pace's input.
{
  const P = await import('./src/lib/pace.ts')
  const win = (ms) => ({ recentMs: ms, rfMs: ms * 0.8, fineMs: ms * 0.7, workers: 1, maxRate: 15, side: 960, startSide: 960, rate: 15, gpu: false, frameSide: 960, frameRate: 30, nominal: 30 })
  const slow = P.pace(win(2800)), fast = P.pace(win(40))
  if (!T.paceLowersDetection(slow, 960, 15)) fail('a slow device: the pace lowered nothing the tiles would stop for: ' + JSON.stringify(slow))
  if (T.paceLowersDetection(fast, 960, 15)) fail('a device that keeps up stops the tiles: ' + JSON.stringify(fast))
  if (!T.paceLowersDetection({ reduced: true, side: 960, rate: 15 }, 960, 15)) fail('a reduced video does not stop the tiles')
  if (!T.paceLowersDetection({ reduced: false, side: 640, rate: 15 }, 960, 15) || !T.paceLowersDetection({ reduced: false, side: 960, rate: 8 }, 960, 15)) fail('a lower size or rate does not stop the tiles')
}
if (T.tileHiddenWait(100, 0) !== 0 || T.tileHiddenWait(100, 90) !== 0 || T.tileHiddenWait(100, 160) !== 60) fail('the YuNet wait the tiles hide')
// the second decode starts only for a plan with tiles: a frame 5% over the GPU's 1280 fits it, not the CPU's 960 (the GPU left later: the tiles are cut from the main frame then)
if (T.tilePlan(1344, 756, 1280).length !== 0 || T.tilePlan(1280, 720, 960).length === 0) fail('the plan at the GPU side and the CPU side')
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('tiles: ok')
