// The full-screen preview: a button on the stage's transport; the video fills the screen on black (letterboxed or pillarboxed) and shows what is exported
// (blurs, subtitles, cuts skipped), with no outlines, handles, safe zone or editing gestures; minimal controls (play / pause, a seek bar with the time, exit)
// that hide while playing; Esc or the button return to the editor at the same time. Both the Fullscreen API and the CSS fallback (no API), phone and desktop.
// Run: node tests/fullscreen.cjs <url> <9:16 video> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra
const rect = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { l: b.left, t: b.top, w: b.width, h: b.height, r: b.right, b: b.bottom } }, sel)

async function open(b, view, sheet, noApi) {
  const ctx = await b.newContext({ viewport: view, locale: 'he-IL', hasTouch: sheet, isMobile: sheet, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  if (noApi) await ctx.addInitScript(() => { try { Element.prototype.requestFullscreen = undefined; Element.prototype.webkitRequestFullscreen = undefined } catch {} })
  const p = await ctx.newPage()
  await p.goto(q(sheet ? '&sheet=1' : '&sheet=0'))
  await p.waitForTimeout(800)
  await p.setInputFiles('.hero input[type=file]', video)
  await p.waitForSelector('.ready')
  await p.click('.blur-faces')
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(1000)
  if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
  return p
}
const seek = async (p, t) => { await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, t); await p.waitForTimeout(350) }

async function run(b, name, view, sheet, noApi) {
  const p = await open(b, view, sheet, noApi)
  const errs = []
  p.on('pageerror', (e) => errs.push(e.message))
  await seek(p, 1.3)
  const t0 = await p.evaluate(() => document.querySelector('video').currentTime)
  await p.screenshot({ path: `${out}/${name}-0-editor.png` })
  if (!(await p.$('.transport .fs-open'))) fail(`${name}: no full-screen button on the stage`)
  await p.click('.transport .fs-open')
  await p.waitForSelector('.screen.fs .fs-chrome', { timeout: 3000 })
  await p.waitForTimeout(500)
  const api = await p.evaluate(() => !!document.fullscreenElement)
  if (noApi && api) fail(`${name}: the API was used though it is gone`)
  const s = await rect(p, '.screen.fs')
  if (Math.abs(s.l) > 0.6 || Math.abs(s.t) > 0.6 || Math.abs(s.w - view.width) > 0.6 || Math.abs(s.h - view.height) > 0.6) fail(`${name}: the screen is not the window ${JSON.stringify(s)}`)
  // The video is centred on the screen, whole, at its own proportions, and as big as it can be.
  const v = await rect(p, '.screen.fs .view')
  const ratio = await p.evaluate(() => { const c = document.querySelector('.screen.fs .view canvas'); return c.width / c.height })
  if (Math.abs(v.w / v.h - ratio) > 0.02) fail(`${name}: the video's proportions are wrong ${v.w / v.h} vs ${ratio}`)
  if (v.w > view.width + 0.6 || v.h > view.height + 0.6) fail(`${name}: the video is bigger than the screen`)
  if (Math.abs(v.w - view.width) > 1.5 && Math.abs(v.h - view.height) > 1.5) fail(`${name}: the video does not fill one dimension of the screen ${JSON.stringify(v)}`)
  if (Math.abs((v.l + v.r) / 2 - view.width / 2) > 1 || Math.abs((v.t + v.b) / 2 - view.height / 2) > 1) fail(`${name}: the video is not centred`)
  // No editing chrome: no outlines layer, no safe zone, no hint, no gestures on the screen.
  const shown = await p.evaluate(() => ({
    rings: getComputedStyle(document.querySelector('.screen.fs .view .rings')).display,
    safe: !!document.querySelector('.screen.fs .safe-float, .screen.fs .safe-bar'),
    others: [...document.querySelectorAll('.screen.fs > *')].filter((e) => getComputedStyle(e).display !== 'none' && !e.matches('.view, video, .fs-chrome')).map((e) => e.className),
  }))
  if (shown.rings !== 'none') fail(`${name}: the outlines layer shows`)
  if (shown.safe) fail(`${name}: the safe zone shows`)
  if (shown.others.length) fail(`${name}: editing chrome in the preview ${shown.others}`)
  for (const sel of ['.fs-exit', '.fs-play', '.fs-seek', '.fs-time']) if (!(await p.$(sel))) fail(`${name}: no ${sel}`)
  const label = await p.textContent('.fs-time')
  if (!/\d:\d\d.*\/.*\d:\d\d/.test(label)) fail(`${name}: the time says "${label}"`)
  await p.screenshot({ path: `${out}/${name}-1-fullscreen.png` })
  // A tap on the video does not select or add anything (and does not play): it only shows / hides the controls.
  const selBefore = await p.evaluate(() => document.querySelector('.screen').className)
  await p.mouse.click(view.width / 2, view.height / 2)
  await p.waitForTimeout(250)
  if (await p.evaluate(() => document.querySelector('.screen').className.includes(' sel'))) fail(`${name}: a tap selected a blur in the preview (${selBefore})`)
  if (!(await p.evaluate(() => document.querySelector('video').paused))) fail(`${name}: a tap on the preview started the video`)
  // Play: the controls hide by themselves, a tap brings them back, and the time moves.
  await p.evaluate(() => { document.querySelector('.fs-chrome').classList.contains('idle') })
  await p.click('.fs-play')
  await p.waitForFunction(() => document.querySelector('.fs-chrome.idle'), null, { timeout: 6000 })
  await p.waitForTimeout(500)
  const hidden = await p.evaluate(() => getComputedStyle(document.querySelector('.fs-chrome')).opacity)
  if (Number(hidden) > 0.05) fail(`${name}: the controls did not hide (${hidden})`)
  await p.screenshot({ path: `${out}/${name}-2-controls-hidden.png` })
  await p.mouse.click(view.width / 2, view.height / 2)
  await p.waitForFunction(() => !document.querySelector('.fs-chrome.idle'), null, { timeout: 3000 })
  await p.click('.fs-play')
  await p.waitForTimeout(300)
  const t1 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (t1 <= t0 + 0.05) fail(`${name}: the video did not play (${t0} -> ${t1})`)
  // The seek bar moves the video.
  await p.evaluate(() => { const r = document.querySelector('.fs-seek'); r.value = '0.5'; r.dispatchEvent(new Event('input', { bubbles: true })) })
  await p.waitForTimeout(400)
  const t2 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (Math.abs(t2 - 0.5) > 0.3) fail(`${name}: the seek bar did not seek (${t2})`)
  await seek(p, 1.3)
  // Exit by Esc: back in the editor, at the same time, the screen is the stage again.
  await p.focus('.fs-seek')
  await p.keyboard.press('Escape')
  await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 })
  await p.waitForTimeout(400)
  if (await p.evaluate(() => !!document.fullscreenElement)) fail(`${name}: still in the native full screen after Esc`)
  const t3 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (Math.abs(t3 - 1.3) > 0.1) fail(`${name}: the time is ${t3} after leaving`)
  const back = await rect(p, '.player > .screen')
  if (back.w >= view.width + 1 && back.h >= view.height + 1) fail(`${name}: the stage is still the whole window`)
  // And by the button.
  await p.click('.transport .fs-open'); await p.waitForSelector('.screen.fs .fs-exit')
  await p.click('.fs-exit'); await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 })
  await p.screenshot({ path: `${out}/${name}-3-back-in-the-editor.png` })
  if (errs.length) fail(`${name}: page errors ${errs.join('; ')}`)
  console.log('ok', name, noApi ? '(CSS fallback)' : api ? '(Fullscreen API)' : '(API refused, CSS layout)')
  await p.context().close()
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    await run(b, 'phone-sheet', { width: 390, height: 844 }, true, false)
    await run(b, 'phone-landscape', { width: 844, height: 390 }, true, false)
    await run(b, 'phone-sheet-fallback', { width: 390, height: 844 }, true, true)
    await run(b, 'desktop', { width: 1366, height: 860 }, false, false)
  } finally { await b.close() }
})().catch((e) => { console.error('FAIL', e.message, (e.stack || '').split('\n').find((l) => l.includes('fullscreen.cjs'))); process.exit(1) })
