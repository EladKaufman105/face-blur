// The cut stretch's restore bar (owner's test of 2.1.0-beta.46): the video must not change size when the playhead passes over a cut (scrubbing or playing),
// and "bring back" appears only after a tap on the cut on the timeline, as a bar like the selected clip's, closed by a tap anywhere else.
// Phone tool sheet (390x844) and the desktop editor, a 9:16 clip.
// Run: node tests/cutbar.cjs <url> <9:16 video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra
const rect = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { l: b.left, t: b.top, w: b.width, h: b.height } }, sel)
const same = (a, b) => a && b && Math.abs(a.l - b.l) < 0.6 && Math.abs(a.t - b.t) < 0.6 && Math.abs(a.w - b.w) < 0.6 && Math.abs(a.h - b.h) < 0.6

async function open(b, view, sheet) {
  const ctx = await b.newContext({ viewport: view, locale: 'he-IL', hasTouch: sheet, isMobile: sheet, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  const p = await ctx.newPage()
  await p.goto(q(sheet ? '&sheet=1' : '&sheet=0'))
  await p.waitForTimeout(800)
  await F.startBlur(p, video)
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(1000)
  if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
  return p
}
const seek = async (p, t) => { await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, t); await p.waitForTimeout(350) }

async function run(b, name, view, sheet) {
  const p = await open(b, view, sheet)
  const errs = []
  p.on('pageerror', (e) => errs.push(e.message))
  await p.click('.tabs button[data-g=edit]'); await p.waitForTimeout(600)
  // The cut lies over the faces of stress_cuts (9.33 to 11.0 s), so a tap on a blur's clip under it is tested for real.
  await seek(p, 9.5); await p.click('.cut-start')
  await seek(p, 10.8); await p.click('.cut-end')
  await p.waitForTimeout(400)
  if (!(await p.$('.tl-cut'))) fail(`${name}: no cut on the timeline`)
  const total = Number(await p.getAttribute('.cut', 'data-total'))
  if (Math.abs(total - 1.3) > 0.2) fail(`${name}: the cut is ${total} s`)
  // The sheet stays where it is (its edit panel open): what the video's size is now is what it must stay.
  const screen0 = await rect(p, '.player > .screen')
  // Scrubbing into the cut, out of it, and into it again: nothing about it shows, and the video does not move.
  const gone = async (what) => {
    if (await p.$('.cut-here')) fail(`${name} ${what}: the old cut banner is back`)
    if (await p.$('.cut-bar')) fail(`${name} ${what}: the cut bar shows without a tap`)
    const txt = await p.evaluate(() => document.body.innerText)
    if (txt.includes('הקטע הזה נחתך')) fail(`${name} ${what}: the text "this part is cut" shows`)
    const now = await rect(p, '.player > .screen')
    if (!same(now, screen0)) fail(`${name} ${what}: the video changed size ${JSON.stringify(screen0)} -> ${JSON.stringify(now)}`)
  }
  for (const t of [9.0, 9.7, 10.2, 10.9, 11.3, 10.0, 8.5]) { await seek(p, t); await gone(`paused at ${t}`) }
  // Playing across it, sampled every 60 ms.
  await seek(p, 8.9)
  await p.evaluate(() => { const v = document.querySelector('video'); window.__r = []; window.__t = setInterval(() => { const b = document.querySelector('.player > .screen').getBoundingClientRect(); window.__r.push([b.left, b.top, b.width, b.height, !!document.querySelector('.cut-bar, .cut-here')]) }, 60); v.play() })
  await p.waitForFunction(() => document.querySelector('video').currentTime > 11.3 || document.querySelector('video').paused, null, { timeout: 30000 })
  const rs = await p.evaluate(() => { clearInterval(window.__t); document.querySelector('video').pause(); return window.__r })
  if (rs.length < 5) fail(`${name}: only ${rs.length} samples while playing`)
  for (const r of rs) {
    if (Math.abs(r[2] - screen0.w) > 0.6 || Math.abs(r[3] - screen0.h) > 0.6 || Math.abs(r[0] - screen0.l) > 0.6 || Math.abs(r[1] - screen0.t) > 0.6) fail(`${name}: the video changed size while playing ${JSON.stringify(r)}`)
    if (r[4]) fail(`${name}: the cut prompt showed while playing`)
  }
  await seek(p, 10)
  await p.screenshot({ path: `${out}/${name}-1-scrubbed-inside-the-cut.png` })
  // A tap on the cut on the timeline: its bar, with Bring back and a close.
  await p.click('.tl-cut')
  await p.waitForSelector('.cut-bar .cut-restore', { timeout: 3000 })
  if (!(await p.$('.cut-bar .cut-bar-close'))) fail(`${name}: no close button on the cut bar`)
  await p.waitForTimeout(500)
  await p.screenshot({ path: `${out}/${name}-2-cut-bar.png` })
  // A blur's clip that lies under the cut wins a tap there (the cut's bar opens on the filmstrip, empty lanes and the cut's edge).
  await p.click('.cut-bar-close'); await p.waitForTimeout(200)
  // (The phone's sheet shows the lanes only when it is raised.)
  for (let i = 0; i < 2 && sheet; i++) { const bt = await p.$('.ts-bigger:not([disabled])'); if (!bt) break; await bt.click(); await p.waitForTimeout(600) }
  await p.waitForSelector('.tl-cut', { timeout: 3000 })
  const over = await p.evaluate(() => {
    const c = document.querySelector('.tl-cut').getBoundingClientRect()
    for (const f of document.querySelectorAll('.tl-face')) {
      const b = f.getBoundingClientRect()
      const l = Math.max(b.left, c.left + 14), r = Math.min(b.right, c.right - 14)
      if (r - l > 6 && b.height > 2) return [(l + r) / 2, (b.top + b.bottom) / 2]
    }
    return null
  })
  if (!over) fail(`${name}: no blur clip lies under the cut (the test needs one) ${JSON.stringify(await p.evaluate(() => ({ cut: [...document.querySelectorAll('.tl-cut')].map((e) => { const b = e.getBoundingClientRect(); return [b.left, b.right, b.top, b.bottom].map(Math.round) }), faces: [...document.querySelectorAll('.tl-face')].map((e) => { const b = e.getBoundingClientRect(); return [b.left, b.right, b.top, b.bottom].map(Math.round) }) })))}`)
  {
    await p.mouse.click(over[0], over[1]); await p.waitForTimeout(300)
    if (await p.$('.cut-bar')) fail(`${name}: a tap on a blur's clip under the cut opened the cut's bar`)
    if (!(await p.$('.blur-bar, .ctx-bar'))) fail(`${name}: a tap on a blur's clip under the cut selected nothing`)
    await p.keyboard.press('Escape'); await p.waitForTimeout(300)
  }
  await p.click('.tl-cut'); await p.waitForSelector('.cut-bar')
  // Tapping elsewhere dismisses it (the video, then the timeline's ruler).
  // (The video's own middle: on a computer a tall video has its column at the side, not in the window's middle.)
  const at = await rect(p, '.player > .screen')
  await p.mouse.click(at.l + at.w / 2, at.t + 40)
  await p.waitForTimeout(300)
  if (await p.$('.cut-bar')) fail(`${name}: the cut bar stayed after a tap elsewhere`)
  // Again, and closed with its own button.
  await p.click('.tl-cut'); await p.waitForSelector('.cut-bar')
  await p.click('.cut-bar-close'); await p.waitForTimeout(300)
  if (await p.$('.cut-bar')) fail(`${name}: the close button did not close the bar`)
  // Again, brought back; and undone.
  await p.click('.tl-cut'); await p.waitForSelector('.cut-bar .cut-restore')
  await p.click('.cut-bar .cut-restore'); await p.waitForTimeout(400)
  if (await p.$('.tl-cut')) fail(`${name}: the cut is still there after "bring back"`)
  if (await p.$('.cut-bar')) fail(`${name}: the bar stayed after "bring back"`)
  if (Number(await p.getAttribute('.cut', 'data-total')) !== 0) fail(`${name}: the cut total is not 0`)
  await p.evaluate(() => { document.activeElement && document.activeElement.blur && document.activeElement.blur() })
  await p.keyboard.press('Control+z'); await p.waitForTimeout(400)
  if (!(await p.$('.tl-cut'))) fail(`${name}: undo did not bring the cut back`)
  await p.screenshot({ path: `${out}/${name}-3-after-restore-and-undo.png` })
  if (errs.length) fail(`${name}: page errors ${errs.join('; ')}`)
  console.log('ok', name)
  await p.context().close()
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    await run(b, 'phone-sheet', { width: 390, height: 844 }, true)
    await run(b, 'desktop', { width: 1366, height: 860 }, false)
  } finally { await b.close() }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
