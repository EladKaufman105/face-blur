// A tap on nothing clears the selection: the video's empty places, the black around it, the blur already selected,
// the timeline (ruler, filmstrip, empty lane, beside the clips) and the row of the play button. A drag, a long press and scrubbing keep it, and the tap
// that clears never also starts playing. Phone tool sheet (390x844, touch) and the desktop editor, a 9:16 clip.
// Run: node tests/tapclear.cjs <url> <9:16 video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra
const rect = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; e.scrollIntoView({ block: 'nearest', inline: 'nearest' }); const b = e.getBoundingClientRect(); return { l: b.left, t: b.top, w: b.width, h: b.height } }, sel)

async function run(b, name, view, phone) {
  const ctx = await b.newContext({ viewport: view, locale: 'he-IL', hasTouch: phone, isMobile: phone, deviceScaleFactor: phone ? 2 : 1 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  const p = await ctx.newPage()
  const errs = []
  p.on('pageerror', (e) => errs.push(e.message))
  await p.goto(q(phone ? '&sheet=1' : '&sheet=0'))
  await p.waitForTimeout(800)
  await F.startBlur(p, video)
  await p.waitForSelector('.tl-face', { timeout: 120000 })
  await p.waitForTimeout(800)
  if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
  const at = (await p.evaluate(() => Number(document.querySelector('.tl-face').dataset.a))) + 0.3
  const seek = async (t) => { await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, t); await p.waitForTimeout(450) }
  const selected = () => p.evaluate(() => !!document.querySelector('.screen.sel, .tl-face.on, .tl-cue.on, .tl-sound.on'))
  const paused = () => p.evaluate(() => document.querySelector('video').paused)
  const tap = async (x, y) => { if (phone) await p.touchscreen.tap(x, y); else await p.mouse.click(x, y); await p.waitForTimeout(500) }
  const cleared = async (what) => {
    if (await selected()) fail(`${name}: a tap ${what} left the selection`)
    if (!(await paused())) fail(`${name}: a tap ${what} also started playing`)
  }
  const kept = async (what) => { if (!(await selected())) fail(`${name}: ${what} cleared the selection`) }

  // A place on the video where a tap selects a blur.
  await seek(at)
  const v = await rect(p, '.screen > .view')
  let face = null
  for (let j = 2; j < 12 && !face; j++) for (let i = 1; i < 8 && !face; i++) {
    await tap(v.l + v.w * i / 8, v.t + v.h * j / 14)
    if (await selected()) face = { fx: i / 8, fy: j / 14 }
    else await seek(at)
  }
  const tapFace = async () => { const r = await rect(p, '.screen > .view'); await tap(r.l + r.w * face.fx, r.t + r.h * face.fy) }
  if (!face) fail(`${name}: no blur under any tap`)
  const select = async () => {
    await seek(at)
    if (await selected()) return
    await tapFace()
    if (!(await selected())) fail(`${name}: a tap on the face did not select its blur`)
    await seek(at)
  }

  // The video: the selected blur itself, and an empty place.
  await tapFace()
  await cleared('on the selected blur')
  await select()
  const v2 = await rect(p, '.screen > .view')
  const empty = { x: v2.l + v2.w * 0.03, y: v2.t + v2.h * 0.03 }
  await tap(empty.x, empty.y)
  await cleared('on an empty part of the video')

  // The black around the video.
  await select()
  const s = await rect(p, '.player > .screen'), v3 = await rect(p, '.screen > .view')
  // Beside it; where the video has its own column at full width (the computer's layout, a tall video), above it.
  const side = v3.l - s.l, above = v3.t - s.t
  if (side >= 8) await tap(s.l + side / 2, s.t + s.h / 2)
  else if (!phone && above >= 4) await tap(s.l + s.w / 2, s.t + above / 2)
  else fail(`${name}: no black around the video (${JSON.stringify([s, v3])})`)
  await cleared('on the black around the video')

  // Not taps: a drag on the video and a long press.
  await select()
  const v4 = await rect(p, '.screen > .view')
  const e4 = { x: v4.l + v4.w * 0.05, y: v4.t + v4.h * 0.05 }
  await p.mouse.move(e4.x, e4.y); await p.mouse.down(); await p.mouse.move(e4.x + 30, e4.y + 30, { steps: 5 }); await p.mouse.up(); await p.waitForTimeout(400)
  await kept('a drag on the video')
  await p.mouse.move(e4.x, e4.y); await p.mouse.down(); await p.waitForTimeout(800); await p.mouse.up(); await p.waitForTimeout(400)
  await kept('a long press on the video')

  // The timeline at its start: everything left of the playhead is beside the clips; the ruler and the filmstrip are never a clip.
  for (const part of ['.tl-ruler', '.tl-strip']) {
    for (const fx of [0.12, 0.7]) {
      await select()
      await seek(0)
      const r = await rect(p, `.tl-scroll ${part}`), tl = await rect(p, '.tl-scroll')
      await kept('moving the playhead')
      await tap(tl.l + tl.w * fx, r.t + r.h / 2)
      await cleared(`on ${part} at ${fx}`)
    }
  }
  await select()
  await seek(0)
  const lane = await rect(p, '.tl-scroll .tl-faces'), tl = await rect(p, '.tl-scroll')
  await tap(tl.l + tl.w * 0.12, lane.t + lane.h / 2)
  await cleared('on the empty lane left of the clips')

  // Scrubbing keeps it (a mouse drags the strip; a finger scrolls it, which the browser never reports as a tap).
  await select()
  const strip = await rect(p, '.tl-scroll .tl-strip')
  const from = await p.evaluate(() => document.querySelector('video').currentTime)
  await p.mouse.move(tl.l + tl.w * 0.7, strip.t + strip.h / 2); await p.mouse.down(); await p.mouse.move(tl.l + tl.w * 0.3, strip.t + strip.h / 2, { steps: 10 }); await p.mouse.up(); await p.waitForTimeout(700)
  await kept('scrubbing the timeline')
  const to = await p.evaluate(() => document.querySelector('video').currentTime)
  if (!phone && !(to > from)) fail(`${name}: the timeline did not scrub (${from} -> ${to})`)

  // The row of the play button: its time.
  await select()
  const time = await rect(p, '.transport .time')
  await tap(time.l + time.w / 2, time.t + time.h / 2)
  await cleared('on the time beside the play button')

  // A cut's bar open: a tap on the video closes it and plays nothing.
  await p.click('.tabs button[data-g=edit]'); await p.waitForTimeout(600)
  await seek(2.0); await p.click('.cut-start')
  await seek(3.0); await p.click('.cut-end')
  await p.waitForSelector('.tl-cut')
  await seek(0)
  const c = await rect(p, '.tl-scroll .tl-cut'), st = await rect(p, '.tl-scroll .tl-strip')
  await seek(2.5)
  const c2 = await rect(p, '.tl-scroll .tl-cut')
  await tap(c2.l + c2.w / 2, st.t + st.h / 2)
  if (!(await p.$('.cut-bar'))) fail(`${name}: a tap on the cut did not open its bar (${JSON.stringify([c, c2])})`)
  const v5 = await rect(p, '.screen > .view')
  await tap(v5.l + v5.w * 0.03, v5.t + v5.h * 0.03)
  if (await p.$('.cut-bar')) fail(`${name}: the cut's bar stayed after a tap on the video`)
  if (!(await paused())) fail(`${name}: the tap that closed the cut's bar started playing`)

  await p.screenshot({ path: `${out}/${name}.png` })
  if (errs.length) fail(`${name}: page errors ${errs.join('; ')}`)
  console.log(`${name}: a tap on nothing clears the selection`)
  await ctx.close()
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    await run(b, 'phone', { width: 390, height: 844 }, true)
    await run(b, 'desktop', { width: 1280, height: 800 }, false)
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
