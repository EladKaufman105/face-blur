// Small, distant faces in Extended detection (a privacy test). A 1080 x 1920 portrait frame with 12 faces 15 to 30 px tall (tests/smallfaces.json: faces of the test-media
// clips, scaled down, on a blurred wall; made here by ffmpeg, no footage committed) is analysed on the CPU path (?backend=wasm): the frames of the analysis are
// decoded at 544 x 960 and the fine pass runs at 960 px, so a 24 px face is 12 px, under RetinaFace's smallest anchor (16 px) and YuNet sees it at 640 px at a third. Before the
// tiled fine pass, Extended at the most sensitive found 1 of the 12 (measured on develop at a945c02); with it, 11. The tiles are cut from the frame at its own size (lib/tiles.ts).
//  - Extended at 100% blurs at least 10 of the 12 (the bar is above today's 1; measured 11), at 0% at least 8 (measured 9), and no box of the run without tiles is lost or
//    shrunk (every one has the same box, to 0.002 of the frame, in every frame): the tiles only add. Few stray boxes: at most 4 more than the faces. The same on classroom.mp4
//    (real faces, 1920 x 1080) at 0% and 100%: Extended's default boxes are equal with and without the tiles.
//  - The stats line says the tiles ran (a count above 0 and their cost); the run without them (?detect=tiles:0) and the default detection have none.
//  - The default detection is unchanged: its boxes on this frame and on the walk clip (6.5 to 8 s) are those the code before the tiles made (tests/smallfaces-normal.json, recorded on develop at
//    a945c02, to 0.002 of the frame), the frames decoded at 544 x 960 as before.
// Run: node tests/smallfaces.cjs <url> <test-media dir> <out dir>      (RECORD=1 writes tests/smallfaces-normal.json from this build: only on the code before a change to the default detection)
const { chromium } = require('playwright')
const fs = require('fs')
const path = require('path')
const { execFileSync } = require('child_process')
const { build } = require('./smallfaces-fixture.cjs')
const [, , url, samples, out] = process.argv
const NORMAL = path.join(__dirname, 'smallfaces-normal.json')
// The bars: what Extended at 100% must blur of the 12 (today's, before the tiles: 1), at 0%, and the most stray boxes.
const BAR_MOST = 10, BAR_DEFAULT = 8, STRAYS = 4

const fail = (m) => { throw new Error(m) }

/** Does a box of [frame] (cx, cy, w, h as fractions) blur the face [l] (px in the frame [W] x [H])? At least 60% of the face inside the box, the box at most 6 times its area. */
function blurs(frame, l, W, H) {
  const lx = l.x / W, ly = l.y / H, lw = l.w / W, lh = l.h / H
  return frame.some(([cx, cy, w, h]) => {
    const ox = Math.max(0, Math.min(cx + w / 2, lx + lw) - Math.max(cx - w / 2, lx)), oy = Math.max(0, Math.min(cy + h / 2, ly + lh) - Math.max(cy - h / 2, ly))
    return ox * oy >= 0.6 * lw * lh && w * h <= 6 * lw * lh
  })
}
/** The same box (cx, cy, w, h as fractions of the frame) to 0.002. */
const same = (p, q) => p.every((v, i) => Math.abs(v - q[i]) <= 0.002)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const fx = build(`${out}/fixture`, samples)
  const walk = `${out}/walk15.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-ss', '6.5', '-i', path.join(samples, 'walk.mp4'), '-t', '1.5', '-an', '-c:v', 'libx264', '-crf', '16', '-pix_fmt', 'yuv420p', walk])
  const cls = `${out}/classroom_short.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-ss', '1', '-i', path.join(samples, 'classroom.mp4'), '-t', '0.27', '-an', '-c:v', 'libx264', '-crf', '14', '-pix_fmt', 'yuv420p', cls])
  const b = await chromium.launch()
  try {
    /** One analysis: the mode, the sensitivity, the page's ?detect= pin; the final boxes of every frame and the log's stats line. */
    const run = async (video, mode, sens, detect = '') => {
      const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'en-US' })).newPage()
      const logs = []
      p.on('console', (m) => logs.push(m.text()))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url + (url.includes('?') ? '&' : '?') + 'detect=dump:1' + (detect ? ',' + detect : ''))
      await p.setInputFiles('.hero input[type=file]', video)
      await p.waitForSelector('.ready')
      await p.waitForFunction(() => document.querySelectorAll('.info-chip').length === 3, null, { timeout: 30000 })
      if (!(await p.$('.detect-controls'))) await p.click('.blur-settings')
      await p.click(`.detect-mode .mode-${mode}`)
      await p.evaluate((v) => { const r = document.querySelector('input.sensitivity'); r.value = String(v); r.dispatchEvent(new Event('input', { bubbles: true })) }, sens)
      const t0 = Date.now()
      await p.click('.blur-faces')
      await p.waitForSelector('.editor, .no-faces, .card.error', { timeout: 900000 })
      const ms = Date.now() - t0
      const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent).catch(() => null)
      if (err) fail('analysis: ' + err)
      const line = logs.find((l) => l.startsWith('ONIT analyze: dump ')) ?? fail('no dump line:\n' + logs.join('\n'))
      const stats = [...logs].reverse().find((l) => l.startsWith('ONIT analyze: stats wasm')) ?? ''
      const tiles = Number(/ · tiles (\d+) \(/.exec(stats)?.[1] ?? 0)
      await p.context().close()
      return { ...JSON.parse(line.slice('ONIT analyze: dump '.length)), ms, tiles, stats }
    }
    const covered = (r, f) => fx.labels.filter((l) => blurs(r.frames[f], l, r.width, r.height)).length

    // ---- the default detection first: as it was before the tiles
    const normalFx = await run(fx.mp4, 'normal', 0)
    const normalWalk = await run(walk, 'normal', 0)
    const round = (r) => r.frames.map((f) => f.map((bx) => bx.map((v) => Math.round(v * 1000) / 1000)))
    if (process.env.RECORD) {
      fs.writeFileSync(NORMAL, JSON.stringify({ about: 'Default (normal) detection on tests/smallfaces.cjs\'s frames, recorded on develop at a945c02 (before the tiles): the final boxes (cx, cy, w, h as fractions) of every frame, and the size the frames were decoded at.', fixture: { iw: normalFx.iw, ih: normalFx.ih, frames: round(normalFx) }, walk: { iw: normalWalk.iw, ih: normalWalk.ih, frames: round(normalWalk) } }))
      console.log('recorded', NORMAL)
      return
    } else {
      const want = JSON.parse(fs.readFileSync(NORMAL, 'utf8'))
      for (const [name, got] of [['fixture', normalFx], ['walk', normalWalk]]) {
        const w = want[name]
        if (got.iw !== w.iw || got.ih !== w.ih) fail(`default detection: the frames of ${name} were decoded at ${got.iw}x${got.ih}, not ${w.iw}x${w.ih}`)
        if (got.frames.length !== w.frames.length) fail(`default detection: ${name} has ${got.frames.length} frames, not ${w.frames.length}`)
        got.frames.forEach((f, i) => {
          if (f.length !== w.frames[i].length) fail(`default detection: ${name} frame ${i} has ${f.length} boxes, not ${w.frames[i].length}`)
          f.forEach((bx, k) => { if (bx.some((v, j) => Math.abs(v - w.frames[i][k][j]) > 0.002)) fail(`default detection: ${name} frame ${i} box ${k} moved: ${bx} vs ${w.frames[i][k]}`) })
        })
      }
      console.log('default detection: the same boxes as before on the fixture and the walk clip')
    }
    if (normalFx.tiles !== 0 || normalWalk.tiles !== 0) fail('the default detection ran tiles')

    // ---- Extended at 100%, without the tiles (today's) and with them
    const before = await run(fx.mp4, 'extended', 1, 'tiles:0')
    const f = Math.floor(before.frames.length / 2), last = before.frames.length - 1
    if (before.tiles !== 0) fail('tiles:0 ran tiles')
    if (before.iw !== 544 || before.ih !== 960 || before.side !== 960) fail(`without tiles the frames are decoded at ${before.iw}x${before.ih}, the fine pass at ${before.side}`)
    const was = covered(before, f)
    console.log(`Extended 100%, no tiles: ${was} of ${fx.labels.length} small faces blurred (decoded ${before.iw}x${before.ih}, fine pass ${before.side} px, scale ${(before.iw / before.width).toFixed(2)}, ${(before.ms / 1000).toFixed(0)} s)`)
    if (was > BAR_MOST - 4) fail(`the fixture is too easy: ${was} of ${fx.labels.length} are blurred without the tiles`)
    const after = await run(fx.mp4, 'extended', 1)
    if (after.tiles < after.frames.length * 6) fail(`the tiles ran ${after.tiles} times for ${after.frames.length} frames (8 tiles each, 6 at least): ` + after.stats)
    // The default detection's frames are exactly develop's: decoded at 544 x 960, whatever the tiles read.
    if (after.iw !== 544 || after.ih !== 960 || after.side !== 960) fail(`with tiles the default frames are decoded at ${after.iw}x${after.ih}, the fine pass at ${after.side}`)
    if (!/tiles \d+ \(\d+ ms a detection\)/.test(after.stats)) fail('the stats line does not report the tiles: ' + after.stats)
    const got = [f, last].map((i) => covered(after, i))
    console.log(`Extended 100%, tiles (${after.tiles} runs, ${after.stats.match(/tiles .*$/)[0]}): ${got.join(' / ')} of ${fx.labels.length} blurred in frames ${f} / ${last} (${(after.ms / 1000).toFixed(0)} s)`)
    if (got.some((c) => c < BAR_MOST)) fail(`Extended at 100% blurred ${got} of ${fx.labels.length} small faces, under ${BAR_MOST}`)
    if (after.frames[f].length > fx.labels.length + STRAYS) fail(`${after.frames[f].length} boxes for ${fx.labels.length} faces`)
    // The tiles only add: every box the run without them made is still there (the base pass sees the frame resampled from its own size, so a box may differ by a hair).
    before.frames.forEach((bf, i) => bf.forEach((bx) => { if (!after.frames[i].some((ax) => same(ax, bx))) fail(`frame ${i}: a box of the run without tiles is gone or moved: ${bx}`) }))

    // ---- Extended at 0%: the tiles' faces are added at the default thresholds
    const base0 = await run(fx.mp4, 'extended', 0, 'tiles:0')
    const at0 = await run(fx.mp4, 'extended', 0)
    const c0 = [covered(base0, f), covered(at0, f), covered(at0, last)]
    console.log(`Extended 0%: ${c0[0]} without tiles, ${c0[1]} / ${c0[2]} with them`)
    if (c0[1] < BAR_DEFAULT || c0[2] < BAR_DEFAULT) fail(`Extended at 0% blurred ${c0.slice(1)} of ${fx.labels.length}, under ${BAR_DEFAULT}`)
    base0.frames.forEach((bf, i) => bf.forEach((bx) => { if (!at0.frames[i].some((ax) => same(ax, bx))) fail(`0%, frame ${i}: a box of the run without tiles is gone or moved: ${bx}`) }))
    if (at0.tiles < at0.frames.length * 6 || base0.tiles !== 0) fail('0%: the tiles ran ' + at0.tiles + ' / ' + base0.tiles)
    // The second decode fails after 3 frames (?detect=nativefail:3): the analysis still finishes, with the tiles on the first frames only, and every default box is as in the run without tiles.
    const failed = await run(fx.mp4, 'extended', 1, 'nativefail:3')
    if (failed.frames.length !== before.frames.length) fail('nativefail: the analysis has ' + failed.frames.length + ' frames, not ' + before.frames.length)
    if (failed.iw !== before.iw || failed.ih !== before.ih) fail('nativefail: the default frames changed')
    before.frames.forEach((bf, i) => bf.forEach((bx) => { if (!failed.frames[i].some((ax) => same(ax, bx))) fail(`nativefail, frame ${i}: a default box is gone or moved: ${bx}`) }))
    if (failed.tiles === 0 || failed.tiles >= after.tiles) fail(`nativefail: the tiles ran ${failed.tiles} times (${after.tiles} with a good second decode)`)
    console.log(`nativefail:3: the analysis finishes (${failed.tiles} tile runs), the default boxes are the same`)
    // The second decode hangs after 3 frames (?detect=nativehang:3): the 5 s wait ends the tiles, the analysis still finishes, every default box is as in the run without tiles.
    const hung = await run(fx.mp4, 'extended', 1, 'nativehang:3')
    if (hung.frames.length !== before.frames.length) fail('nativehang: the analysis has ' + hung.frames.length + ' frames, not ' + before.frames.length)
    if (hung.iw !== before.iw || hung.ih !== before.ih) fail('nativehang: the default frames changed')
    before.frames.forEach((bf, i) => bf.forEach((bx) => { if (!hung.frames[i].some((ax) => same(ax, bx))) fail(`nativehang, frame ${i}: a default box is gone or moved: ${bx}`) }))
    if (hung.tiles === 0 || hung.tiles >= after.tiles) fail(`nativehang: the tiles ran ${hung.tiles} times (${after.tiles} with a good second decode)`)
    console.log(`nativehang:3: the analysis finishes (${hung.tiles} tile runs, ${(hung.ms / 1000).toFixed(0)} s), the default boxes are the same`)
    // Real faces: Extended's default boxes on classroom.mp4 are the same with and without the tiles, at 0% and 100% (the tiles only add).
    for (const sens of [0, 1]) {
      const off = await run(cls, 'extended', sens, 'tiles:0'), on = await run(cls, 'extended', sens)
      if (on.tiles === 0 || off.tiles !== 0) fail(`classroom ${sens}: the tiles ran ${on.tiles} / ${off.tiles}`)
      if (on.iw !== off.iw || on.ih !== off.ih) fail(`classroom ${sens}: the default frames differ: ${on.iw}x${on.ih} vs ${off.iw}x${off.ih}`)
      let n = 0
      off.frames.forEach((bf, i) => bf.forEach((bx) => { n++; if (!on.frames[i].some((ax) => same(ax, bx))) fail(`classroom ${sens}%, frame ${i}: a default box is gone or moved with the tiles: ${bx}`) }))
      if (n === 0) fail('classroom: no faces to compare')
      console.log(`classroom, Extended ${sens * 100}%: the ${n} default boxes are the same with the tiles (${on.frames.reduce((a, f) => a + f.length, 0)} boxes in all)`)
    }
    console.log(`smallfaces: ok (Extended 100%: ${was} -> ${got[0]} of ${fx.labels.length}; analysis ${(before.ms / 1000).toFixed(0)} s -> ${(after.ms / 1000).toFixed(0)} s for ${before.frames.length} frames)`)
    fs.writeFileSync(`${out}/smallfaces.json`, JSON.stringify({ labels: fx.labels.length, before: was, after: got, at0: c0, msBefore: before.ms, msAfter: after.ms, tiles: after.tiles, stats: after.stats }, null, 1))
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
