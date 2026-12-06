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

// Turn the phone: the window (CSS preview) or, inside the native full screen where a window can't be resized, the device's metrics (as Chrome Android does).
async function rot(p, w, h, native) {
  if (!native) { await p.setViewportSize({ width: w, height: h }); return }
  p._c = p._c || await p.context().newCDPSession(p)
  await p._c.send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 2, mobile: true, screenWidth: w, screenHeight: h, screenOrientation: { type: w > h ? 'landscapePrimary' : 'portraitPrimary', angle: w > h ? 90 : 0 } })
  await p.evaluate(() => dispatchEvent(new Event('resize')))
}
const locks = (p) => p.evaluate(() => window.__lock.slice())
async function open(b, view, sheet, noApi) {
  // A phone is upright only outside the full-screen preview (the "turn your phone" screen covers a sideways one): a landscape phone opens upright and turns inside the preview.
  const start = sheet && view.width > view.height && view.height < 500 ? { width: view.height, height: view.width } : view
  const ctx = await b.newContext({ viewport: start, locale: 'he-IL', hasTouch: sheet, isMobile: sheet, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  if (noApi) await ctx.addInitScript(() => { try { Element.prototype.requestFullscreen = undefined; Element.prototype.webkitRequestFullscreen = undefined } catch {} })
  // The orientation lock is recorded (a plain tab refuses it).
  await ctx.addInitScript(() => { window.__lock = []; try { ScreenOrientation.prototype.lock = function (m) { window.__lock.push(m); return Promise.resolve() } } catch {} })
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
  const turned = p.viewportSize().width !== view.width
  if (turned) await rot(p, view.width, view.height, !noApi)
  if (sheet) { await p.waitForTimeout(300); const l = await locks(p); if (!l.includes('any')) fail(`${name}: the preview did not let the phone turn (lock calls ${l})`) }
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
  // A model toast shows once, inside the preview (the page's own is not drawn then: it would be hidden behind the full-screen element).
  if (await p.evaluate(() => !!window.__sayToast)) {
    await p.evaluate(() => window.__sayToast('model toast test'))
    await p.waitForSelector('.model-toast')
    const n = await p.evaluate(() => ({ all: document.querySelectorAll('.model-toast').length, inside: document.querySelectorAll('.screen.fs .model-toast').length }))
    if (n.all !== 1 || n.inside !== 1) fail(`${name}: the model toast shows ${n.all} times, ${n.inside} inside the preview`)
    await p.click('.model-toast').catch(() => {})
    await p.waitForFunction(() => !document.querySelector('.model-toast'))
  }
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
  // (A phone turned in the preview shows the "turn your phone" screen after it: turn it back.)
  if (sheet) { const l = await locks(p); if (l[l.length - 1] !== 'portrait') fail(`${name}: Esc did not lock portrait again (${l})`) }
  if (turned) { await rot(p, view.height, view.width, !noApi); await p.waitForTimeout(400) }
  if (await p.evaluate(() => !!document.fullscreenElement)) fail(`${name}: still in the native full screen after Esc`)
  const t3 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (Math.abs(t3 - 1.3) > 0.1) fail(`${name}: the time is ${t3} after leaving`)
  const back = await rect(p, '.player > .screen')
  if (back.w >= view.width + 1 && back.h >= view.height + 1) fail(`${name}: the stage is still the whole window`)
  // And by the button.
  await p.click('.transport .fs-open'); await p.waitForSelector('.screen.fs .fs-exit')
  await p.evaluate(() => { window.__lock.length = 0 })
  await p.click('.fs-exit'); await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 })
  await p.waitForTimeout(200)
  if (sheet) { const l = await locks(p); if (l[l.length - 1] !== 'portrait') fail(`${name}: the button did not lock portrait again (${l})`) }
  // And by the browser's own exit from the native full screen.
  if (sheet && !noApi) {
    await p.click('.transport .fs-open'); await p.waitForSelector('.screen.fs .fs-exit'); await p.waitForTimeout(300)
    await p.evaluate(() => { window.__lock.length = 0 })
    await p.evaluate(() => document.exitFullscreen())
    await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 })
    await p.waitForTimeout(200)
    const l = await locks(p); if (l[l.length - 1] !== 'portrait') fail(`${name}: the native exit did not lock portrait again (${l})`)
  }
  await p.screenshot({ path: `${out}/${name}-3-back-in-the-editor.png` })
  if (errs.length) fail(`${name}: page errors ${errs.join('; ')}`)
  console.log('ok', name, noApi ? '(CSS fallback)' : api ? '(Fullscreen API)' : '(API refused, CSS layout)')
  await p.context().close()
}

// The native full screen with the phone turning inside it (the device's metrics, as a window can't be resized there): no "turn your phone" screen, the lock
// asked to be free on opening and back to portrait on the native exit.
async function nativeTurn(b) {
  const name = 'phone-native-turn'
  const p = await open(b, { width: 390, height: 844 }, true, false)
  await p.click('.transport .fs-open')
  await p.waitForSelector('.screen.fs .fs-chrome', { timeout: 3000 })
  await p.waitForTimeout(500)
  if (!(await p.evaluate(() => !!document.fullscreenElement))) fail(`${name}: no native full screen`)
  await rot(p, 844, 390, true)
  await p.waitForTimeout(500)
  if (await p.evaluate(() => !!document.querySelector('.rotate-gate'))) fail(`${name}: the screen shows in the native full screen`)
  const l = await locks(p); if (!l.includes('any')) fail(`${name}: no lock('any') (${l})`)
  await p.screenshot({ path: `${out}/${name}-1-fullscreen.png` })
  await p.evaluate(() => { window.__lock.length = 0 })
  await p.evaluate(() => document.exitFullscreen())
  await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 })
  await p.waitForTimeout(300)
  const m = await locks(p); if (m[m.length - 1] !== 'portrait') fail(`${name}: the native exit did not lock portrait again (${m})`)
  console.log('ok', name)
  await p.context().close()
}

// The preview is the export: a playhead inside a cut snaps to the first kept time after it (and is given back on leaving), the seek bar is the exported
// timeline (a time in the cut goes to the kept time after it; the label shows exported time), and subtitles that are not burned in are not shown.
const SRT = '1\n00:00:09,000 --> 00:00:11,400\nשלום לכולם ברוכים הבאים\n'
async function exported(b, name, view, burnOff) {
  const ctx = await b.newContext({ viewport: view, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 1 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  if (burnOff) await ctx.addInitScript(() => { for (const k of ['onit.export', 'onit-beta.export']) localStorage.setItem(k, JSON.stringify({ burn: false, v: 2 })) })
  const p = await ctx.newPage()
  const errs = []
  p.on('pageerror', (e) => errs.push(e.message))
  await p.goto(q('&sheet=1'))
  await p.waitForTimeout(800)
  await p.setInputFiles('.hero input[type=file]', video)
  await p.waitForSelector('.ready')
  await p.click('.blur-faces')
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(1000)
  if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
  fs.writeFileSync(`${out}/in.srt`, SRT)
  await p.click('.tabs button[data-g=subs]'); await p.waitForTimeout(600)
  await p.setInputFiles('.srt-import input', `${out}/in.srt`); await p.waitForTimeout(1500)
  if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await p.waitForTimeout(500) }
  await p.click('.tabs button[data-g=edit]'); await p.waitForTimeout(600)
  await seek(p, 9.5); await p.click('.cut-start')
  await seek(p, 10.8); await p.click('.cut-end'); await p.waitForTimeout(400)
  if (await p.$('.panel-done:visible')) { await p.click('.panel-done:visible'); await p.waitForTimeout(500) }
  const dur = await p.evaluate(() => document.querySelector('video').duration)
  // Opening inside the cut.
  await seek(p, 10.0)
  await p.evaluate(() => document.activeElement && document.activeElement.blur())
  await p.evaluate(() => document.querySelector('.fs-open').scrollIntoView())
  await p.click('.fs-open'); await p.waitForSelector('.screen.fs .fs-chrome'); await p.waitForTimeout(700)
  const t0 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (t0 < 10.79 || t0 > 11.0) fail(`${name}: opened inside the cut at 10.0 and the preview is at ${t0} (not the first kept time, 10.8)`)
  // Leaving at once gives the editor its own time back (the preview only snapped out of the cut).
  await p.click('.fs-exit'); await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 }); await p.waitForTimeout(400)
  const tb = await p.evaluate(() => document.querySelector('video').currentTime)
  if (Math.abs(tb - 10.0) > 0.1) fail(`${name}: the editor's time is ${tb} after the preview (it was 10.0 in the cut)`)
  await p.evaluate(() => document.querySelector('.fs-open').scrollIntoView())
  await p.click('.fs-open'); await p.waitForSelector('.screen.fs .fs-chrome'); await p.waitForTimeout(700)
  // Leaving by the browser's own way out of the native full screen (its Esc or Back) gives the time back too, once.
  if (await p.evaluate(() => !!document.fullscreenElement)) {
    await p.click('.fs-exit'); await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 }); await p.waitForTimeout(300)
    await p.evaluate(() => document.querySelector('.fs-open').scrollIntoView())
    await p.click('.fs-open'); await p.waitForSelector('.screen.fs .fs-chrome'); await p.waitForTimeout(700)
    if (await p.evaluate(() => !!document.fullscreenElement)) {
      await p.evaluate(() => document.exitFullscreen()); await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 }); await p.waitForTimeout(400)
      const tn = await p.evaluate(() => document.querySelector('video').currentTime)
      if (Math.abs(tn - 10.0) > 0.1) fail(`${name}: the editor's time is ${tn} after the browser left the full screen (it was 10.0 in the cut)`)
      await p.evaluate(() => document.querySelector('.fs-open').scrollIntoView())
      await p.click('.fs-open'); await p.waitForSelector('.screen.fs .fs-chrome'); await p.waitForTimeout(700)
    }
  }
  // The label is exported time: its total is the video less the cut.
  const label = await p.textContent('.fs-time')
  const secs = (m) => { const [a, b2] = m.trim().split(':').map(Number); return a * 60 + b2 }
  const [now, tot] = label.split('/').map(secs)
  if (Math.abs(tot - (dur - 1.3)) > 1.01) fail(`${name}: the label's total is ${tot} s, the exported length is about ${(dur - 1.3).toFixed(1)} s ("${label}")`)
  if (Math.abs(now - 9.5) > 1.01) fail(`${name}: the label's time is ${now} s at source 10.8 s (exported 9.5 s) ("${label}")`)
  // The seek bar is the exported timeline: 9.7 s of it is 11.0 s of the source; its own end is the last kept time.
  await p.evaluate(() => { const r = document.querySelector('.fs-seek'); r.value = '9.5'; r.dispatchEvent(new Event('input', { bubbles: true })) })
  await p.waitForTimeout(500)
  const t1 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (t1 < 10.79 || t1 > 11.0) fail(`${name}: the seek bar at the cut's start (exported 9.5 s) went to ${t1}, not the kept time after the cut`)
  await p.evaluate(() => { const r = document.querySelector('.fs-seek'); r.value = r.max; r.dispatchEvent(new Event('input', { bubbles: true })) })
  await p.waitForTimeout(500)
  const t2 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (t2 < dur - 1.5 || t2 > dur + 0.01) fail(`${name}: the seek bar's end went to ${t2} (the video is ${dur} s)`)
  // A cut to the end of the video (its end is the last frame's time, which stays: the exact tail rule, a cut to the very end, is in cutsnap.cjs):
  // the bar's end is a kept time, never inside the cut.
  await seek(p, dur - 1.0)
  await p.evaluate(() => document.querySelector('.fs-exit').click()); await p.waitForFunction(() => !document.querySelector('.screen.fs'), null, { timeout: 3000 })
  await p.click('.tabs button[data-g=edit]'); await p.waitForTimeout(600)
  await p.click('.cut-start'); await seek(p, dur); await p.click('.cut-end'); await p.waitForTimeout(400)
  await p.evaluate(() => document.querySelector('.fs-open').scrollIntoView())
  await p.click('.fs-open'); await p.waitForSelector('.screen.fs .fs-chrome'); await p.waitForTimeout(600)
  await p.evaluate(() => { const r = document.querySelector('.fs-seek'); r.value = r.max; r.dispatchEvent(new Event('input', { bubbles: true })) })
  await p.waitForTimeout(500)
  const t4 = await p.evaluate(() => document.querySelector('video').currentTime)
  if (t4 > dur - 1.0 + 0.01 && t4 < dur - 0.06) fail(`${name}: with a cut to the end the bar's end went to ${t4}, inside the cut (it starts at ${dur - 1.0})`)
  // The subtitle (9.0 to 11.4 s) is drawn in the preview only when it is burned in.
  await p.evaluate(() => { const v = document.querySelector('video'); v.currentTime = 9.2 }); await p.waitForTimeout(800)
  const ink = await p.evaluate(() => [...document.querySelectorAll('.screen.fs .view canvas')].reduce((n, c) => { try { const g = c.getContext('2d'); if (!g) return n; const d = g.getImageData(0, 0, c.width, c.height).data; let k = 0; for (let i = 3; i < d.length; i += 4) if (d[i] > 0) k++; return n + k } catch { return n } }, 0))
  await p.screenshot({ path: `${out}/${name}-sub.png` })
  await p.close().catch(() => {})
  await ctx.close()
  if (errs.length) fail(`${name}: page errors ${errs.join('; ')}`)
  return ink
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    await run(b, 'phone-sheet', { width: 390, height: 844 }, true, false)
    await run(b, 'phone-landscape', { width: 844, height: 390 }, true, true)
    await nativeTurn(b)
    await run(b, 'phone-sheet-fallback', { width: 390, height: 844 }, true, true)
    await run(b, 'desktop', { width: 1366, height: 860 }, false, false)
    const on = await exported(b, 'export-burn-on', { width: 390, height: 844 }, false)
    const off = await exported(b, 'export-burn-off', { width: 390, height: 844 }, true)
    if (!(on > off + 150)) fail(`the subtitle is drawn in the preview with the burn on (${on} px) and not with it off (${off} px) : it must differ`)
    console.log('ok exported time and burn', on, off)
  } finally { await b.close() }
})().catch((e) => { console.error('FAIL', e.message, (e.stack || '').split('\n').find((l) => l.includes('fullscreen.cjs'))); process.exit(1) })
