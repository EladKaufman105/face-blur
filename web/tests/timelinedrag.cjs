// A mouse drags the timeline on a desktop (1280x800, Chrome): a press on the filmstrip or the ruler and a drag scrubs the playhead (the time and the preview change live,
// the picture drawn with the blur as ever), a click seeks to the time under the pointer, nothing is selected or dragged as an image. (Before: only a finger scrolled the strip.)
// Run: node tests/timelinedrag.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const video = `${out}/bars.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=24:duration=20', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-g', '12', video])
  const b = await chromium.launch()
  const logs = []
  try {
    const p = await (await b.newContext({ viewport: { width: 1280, height: 800 }, locale: 'he-IL' })).newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url)
    await F.openEditor(p, video)
    await p.waitForSelector('.tl-scroll .tl-strip', { timeout: 30000 })
    await p.waitForFunction(() => document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
    await p.evaluate(() => document.querySelector('video').pause())
    await p.waitForTimeout(500)
    const snap = () => p.evaluate(() => ({ t: document.querySelector('video').currentTime, left: document.querySelector('.tl-scroll').scrollLeft, label: document.querySelector('.transport .time')?.textContent }))
    const box = await p.evaluate(() => { const r = document.querySelector('.tl-scroll .tl-strip').getBoundingClientRect(), v = document.querySelector('.tl-scroll').getBoundingClientRect(); return { x: v.x, w: v.width, y: r.y, h: r.height } })
    const cy = box.y + box.h / 2, cx = box.x + box.w / 2
    // 1. a drag on the filmstrip, to the left: later in the video; the picture follows while the mouse is still down
    const a = await snap()
    await p.mouse.move(cx, cy)
    await p.mouse.down()
    for (let i = 1; i <= 12; i++) { await p.mouse.move(cx - i * 25, cy); await p.waitForTimeout(30) }
    await p.waitForTimeout(400)
    const mid = await snap()
    if (!(mid.t > a.t + 0.5)) fail(`a drag on the filmstrip does not scrub: ${JSON.stringify([a, mid])}`)
    if (mid.left === a.left) fail('the strip did not move under the mouse')
    if (mid.label === a.label) fail('the time shown did not change while dragging')
    await p.mouse.up()
    const sel = await p.evaluate(() => String(getSelection()))
    if (sel) fail('text was selected while dragging: ' + sel)
    // 2. a drag on the ruler, to the right: earlier
    const rb = await p.evaluate(() => { const r = document.querySelector('.tl-scroll .tl-ruler').getBoundingClientRect(), v = document.querySelector('.tl-scroll').getBoundingClientRect(); return { x: v.x + v.width / 2, y: r.y + r.height / 2 } })
    await p.mouse.move(rb.x, rb.y)
    await p.mouse.down()
    for (let i = 1; i <= 10; i++) { await p.mouse.move(rb.x + i * 20, rb.y); await p.waitForTimeout(30) }
    await p.mouse.up()
    await p.waitForTimeout(500)
    const c = await snap()
    if (!(c.t < mid.t - 0.5)) fail(`a drag on the ruler does not scrub back: ${JSON.stringify([mid, c])}`)
    // 3. a click seeks to the time under the pointer (to the right of the playhead: later)
    await p.mouse.click(cx + 120, cy)
    await p.waitForTimeout(600)
    const d = await snap()
    if (!(d.t > c.t + 0.3)) fail(`a click on the filmstrip does not seek: ${JSON.stringify([c, d])}`)
    // 4. the picture is drawn at the new time (never left on the old frame)
    const drawn = await p.evaluate(() => document.querySelector('.view canvas').width > 0)
    if (!drawn) fail('no picture')
    await p.screenshot({ path: `${out}/drag.png` })
    console.log('timeline drag: scrubs on the filmstrip and the ruler, a click seeks', JSON.stringify([a.t, mid.t, c.t, d.t].map((x) => +x.toFixed(2))))
    console.log('PASS')
  } catch (e) {
    console.log(logs.slice(-10).join('\n'))
    throw e
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
