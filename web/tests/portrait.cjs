// A phone is upright only: held sideways (short side under 500, coarse pointer) outside the full-screen preview it shows the "turn your phone"
// screen over everything, with playback paused and nothing unmounted; turned back, the editor is as it was. Full screen in landscape shows
// none; a tablet (1024x768) and a desktop never show it. The manifest has no orientation.
// Run: node tests/portrait.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra
const gate = (p) => p.evaluate(() => { const e = document.querySelector('.rotate-gate'); if (!e) return null; const b = e.getBoundingClientRect(); return { w: b.width, h: b.height, text: e.textContent } })

const cdp = (p, m) => p.context().newCDPSession(p).then((c) => c.send('Emulation.setDeviceMetricsOverride', { deviceScaleFactor: 2, ...m }).then(() => c))
const turn = async (p, c, w, h, landscape) => { await c.send('Emulation.setDeviceMetricsOverride', { width: w, height: h, deviceScaleFactor: 2, mobile: true, screenWidth: w, screenHeight: h, screenOrientation: { type: landscape ? 'landscapePrimary' : 'portraitPrimary', angle: landscape ? 90 : 0 } }); await p.evaluate(() => dispatchEvent(new Event('resize'))); await p.waitForTimeout(500) }
async function open(b, view, touch, noApi) {
  const ctx = await b.newContext({ viewport: view, locale: 'he-IL', hasTouch: touch, isMobile: touch, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  // (Resizing a window that is in the native full screen is refused in headless Chromium: the preview here is the CSS one, which the page treats the same.)
  if (noApi) await ctx.addInitScript(() => { try { Element.prototype.requestFullscreen = undefined; Element.prototype.webkitRequestFullscreen = undefined } catch {} })
  await ctx.addInitScript(() => { window.__lock = []; try { ScreenOrientation.prototype.lock = function (m) { window.__lock.push(m); return Promise.resolve() } } catch {} })
  const p = await ctx.newPage()
  await p.goto(q('&sheet=0'))
  await p.waitForTimeout(800)
  return p
}
async function toEditor(p) {
  await p.setInputFiles('.hero input[type=file]', video)
  await p.waitForSelector('.ready')
  await p.click('.blur-faces')
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(1000)
  if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    // The manifest has no orientation (a tablet stays free to turn; an installed phone is locked by the page).
    {
      const p = await open(b, { width: 390, height: 844 }, true)
      const m = await p.evaluate(() => fetch(document.querySelector('link[rel=manifest]').href).then((r) => r.json()))
      if (m.orientation) fail(`the manifest locks the orientation (${m.orientation}): a tablet must stay free; the page locks a phone`)
      // The home screen on a phone held sideways: the screen covers it too.
      await p.setViewportSize({ width: 740, height: 360 })
      await p.waitForTimeout(400)
      const g = await gate(p)
      if (!g) fail('no screen on the home page of a sideways phone')
      if (!g.text.includes('סובב את הטלפון לאורך כדי לערוך') || !g.text.includes('Rotate your phone to portrait to edit')) fail(`text: ${g.text}`)
      await p.screenshot({ path: `${out}/home-landscape.png` })
      await p.setViewportSize({ width: 390, height: 844 })
      await p.waitForTimeout(300)
      if (await gate(p)) fail('the screen stays after turning back (home)')
      await p.context().close()
    }

    // A phone in the editor.
    {
      const p = await open(b, { width: 390, height: 844 }, true, true)
      const errs = []
      p.on('pageerror', (e) => errs.push(e.message))
      await toEditor(p)
      if (await gate(p)) fail('the screen shows on an upright phone')
      await p.evaluate(() => { const v = document.querySelector('video'); v.pause(); v.currentTime = 1.2 })
      await p.waitForTimeout(300)

      await p.evaluate(() => document.querySelector('video').play())
      await p.waitForTimeout(500)
      if (await p.evaluate(() => document.querySelector('video').paused)) fail('the video did not play')
      // The focus (a tab's button) is given back when the screen goes.
      await p.evaluate(() => { const b = document.querySelector('.editor .tabs button'); b.focus(); b.setAttribute('data-was-focused', '1') })
      const before = await p.evaluate(() => ({ tab: document.querySelector('.editor .tabs')?.innerHTML.length, el: !!document.querySelector('.editor') }))
      await p.screenshot({ path: `${out}/phone-portrait.png` })
      // Sideways: the screen, playback paused, the editor still there.
      await p.setViewportSize({ width: 740, height: 360 })
      await p.waitForTimeout(500)
      const g = await gate(p)
      if (!g) fail('no screen on a sideways phone in the editor')
      if (Math.abs(g.w - 740) > 1 || Math.abs(g.h - 360) > 1) fail(`the screen does not fill the window ${JSON.stringify(g)}`)
      if (!(await p.evaluate(() => document.querySelector('video').paused))) fail('playback was not paused under the screen')
      if (!(await p.$('.editor'))) fail('the editor unmounted under the screen')
      // Keys do nothing under the screen: L (play), Space and the arrows.
      const k0 = await p.evaluate(() => document.querySelector('video').currentTime)
      for (const k of ['l', ' ', 'ArrowRight', 'ArrowRight', 'k']) await p.keyboard.press(k)
      await p.waitForTimeout(400)
      const k1 = await p.evaluate(() => ({ paused: document.querySelector('video').paused, t: document.querySelector('video').currentTime }))
      if (!k1.paused || Math.abs(k1.t - k0) > 0.01) fail(`keys acted on the editor under the screen ${JSON.stringify({ k0, ...k1 })}`)
      await p.screenshot({ path: `${out}/phone-landscape-editor.png` })
      // Turned back: gone, the editor as it was (same node, same time, still paused).
      const t1 = await p.evaluate(() => document.querySelector('video').currentTime)
      await p.setViewportSize({ width: 390, height: 844 })
      await p.waitForTimeout(500)
      if (await gate(p)) fail('the screen stays after turning back')
      if (!(await p.evaluate(() => document.activeElement?.getAttribute('data-was-focused') === '1'))) fail('the focus was not given back when the screen went')
      const after = await p.evaluate(() => ({ tab: document.querySelector('.editor .tabs')?.innerHTML.length, el: !!document.querySelector('.editor'), t: document.querySelector('video').currentTime }))
      if (after.tab !== before.tab || !after.el) fail('the editor changed across the turn')
      if (Math.abs(after.t - t1) > 0.05) fail('the time moved across the turn')
      await p.screenshot({ path: `${out}/phone-back.png` })

      // Full screen in landscape: no screen.
      await p.waitForSelector('.transport .fs-open')
      await p.click('.transport .fs-open')
      await p.waitForSelector('.screen.fs .fs-chrome', { timeout: 3000 })
      await p.setViewportSize({ width: 740, height: 360 })
      await p.waitForTimeout(500)
      if (await gate(p)) fail('the screen shows in the full-screen preview')
      await p.screenshot({ path: `${out}/phone-landscape-fullscreen.png` })
      // Leaving it while sideways: the screen comes (the lock back to portrait is refused in a plain tab).
      await p.click('.fs-exit')
      await p.waitForTimeout(500)
      if (!(await gate(p))) fail('no screen after leaving the preview while sideways')
      await p.setViewportSize({ width: 390, height: 844 })
      await p.waitForTimeout(400)
      if (await gate(p)) fail('the screen stays after turning back (after the preview)')
      if (errs.length) fail('page errors: ' + errs.join(' | '))
      await p.context().close()
    }

    // A tablet and a desktop: never.
    for (const [name, view, touch] of [['tablet', { width: 1024, height: 768 }, true], ['tablet-portrait', { width: 768, height: 1024 }, true], ['desktop', { width: 1280, height: 720 }, false], ['desktop-short', { width: 740, height: 360 }, false]]) {
      const p = await open(b, view, touch)
      if (await gate(p)) fail(`${name}: the screen shows`)
      await p.screenshot({ path: `${out}/${name}.png` })
      await p.context().close()
    }
    // A tablet / foldable / touch desktop in a narrow window: the SCREEN is big, so never (Split View, Slide Over, a snapped window).
    for (const [name, vp, scr, mobile] of [['ipad-slideover', { width: 375, height: 768 }, { screenWidth: 1024, screenHeight: 768 }, true], ['android-tablet-third', { width: 420, height: 800 }, { screenWidth: 1280, screenHeight: 800 }, true], ['fold-inner-split', { width: 420, height: 701 }, { screenWidth: 841, screenHeight: 701 }, true], ['touch-desktop-snap', { width: 683, height: 384 }, { screenWidth: 1366, screenHeight: 768 }, false]]) {
      const p = await open(b, vp, true)
      await cdp(p, { ...vp, mobile, ...scr, screenOrientation: { type: 'landscapePrimary', angle: 90 } })
      await p.evaluate(() => dispatchEvent(new Event('resize')))
      await p.waitForTimeout(400)
      if (await gate(p)) fail(`${name}: the screen shows`)
      if (name === 'ipad-slideover') await p.screenshot({ path: `${out}/tablet-split-view.png` })
      await p.context().close()
    }

    // The older fallback: no screen.orientation, only window.orientation (and the page's shape for it).
    {
      const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2 })
      await ctx.addInitScript(() => { Object.defineProperty(screen, 'orientation', { get: () => undefined }); Object.defineProperty(window, 'orientation', { get: () => (innerWidth > innerHeight ? 90 : 0) }) })
      const p = await ctx.newPage()
      await p.goto(q('&sheet=0'))
      await p.waitForTimeout(800)
      if (await gate(p)) fail('window.orientation: the screen shows upright')
      await p.setViewportSize({ width: 740, height: 360 })
      await p.waitForTimeout(400)
      if (!(await gate(p))) fail('window.orientation: no screen sideways')
      await p.setViewportSize({ width: 390, height: 844 })
      await p.waitForTimeout(400)
      if (await gate(p)) fail('window.orientation: the screen stays')
      await ctx.close()
    }

    // The export screen sits under the screen (the export goes on, the page is inert), and the result video's own native full screen, turning to landscape: no screen, no pause.
    {
      const p = await open(b, { width: 390, height: 844 }, true)
      const c = await cdp(p, { width: 390, height: 844, mobile: true, screenWidth: 390, screenHeight: 844, screenOrientation: { type: 'portraitPrimary', angle: 0 } })
      await toEditor(p)
      await p.click('.export-bar .btn.primary'); await p.waitForSelector('.export-sheet')
      await p.click('.export-go')
      await p.waitForSelector('main .progress', { timeout: 60000 })
      await turn(p, c, 844, 390, true)
      if (!(await gate(p))) fail('no screen over the export')
      if (!(await p.evaluate(() => document.getElementById('app').inert))) fail('the page is not inert under the screen')
      await p.screenshot({ path: `${out}/export-under-screen.png` })
      await p.waitForSelector('.result video, .card.error', { timeout: 600000 })
      if (await p.$('.card.error')) fail('the export failed under the screen')
      await turn(p, c, 390, 844, false)
      if (await gate(p)) fail('the screen stays after the export')
      if (await p.evaluate(() => document.getElementById('app').inert)) fail('the page stays inert')
      await p.evaluate(async () => { const v = document.querySelector('.result video'); v.muted = true; await v.play() })
      await p.waitForTimeout(400)
      const fs = await p.evaluate(async () => { try { await document.querySelector('.result video').requestFullscreen(); return !!document.fullscreenElement } catch { return false } })
      if (!fs) fail('the result video did not go native full screen')
      await p.waitForTimeout(300)
      if (!(await p.evaluate(() => window.__lock)).includes('any')) fail('the result video\'s native full screen did not let the phone turn')
      // The page is shown again (from another app) inside that full screen: no lock back to portrait.
      await p.evaluate(() => { window.__lock.length = 0; Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => window.__vis || 'visible' }); window.__vis = 'hidden'; document.dispatchEvent(new Event('visibilitychange')); window.__vis = 'visible'; document.dispatchEvent(new Event('visibilitychange')) })
      await p.waitForTimeout(200)
      if ((await p.evaluate(() => window.__lock)).includes('portrait')) fail('visibilitychange locked portrait inside the result video\'s native full screen')
      await turn(p, c, 844, 390, true)
      if (await gate(p)) fail('the screen shows over the result video in native full screen')
      if (await p.evaluate(() => document.querySelector('.result video').paused)) fail('the result video was paused in its native full screen')
      await p.screenshot({ path: `${out}/result-fullscreen-landscape.png` })
      // Out of that full screen: upright again.
      await p.evaluate(() => { window.__lock.length = 0; return document.exitFullscreen() })
      await p.waitForTimeout(300)
      const lk = await p.evaluate(() => window.__lock)
      if (lk[lk.length - 1] !== 'portrait') fail(`no lock('portrait') after the result video's full screen (${lk})`)
      await p.context().close()
    }
    console.log('portrait: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
