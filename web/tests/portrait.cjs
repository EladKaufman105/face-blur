// A phone is upright only: held sideways (short side under 500, coarse pointer) outside the full-screen preview it shows the "turn your phone"
// screen over everything, with playback paused and nothing unmounted; turned back, the editor is as it was. Full screen in landscape shows
// none; a tablet (1024x768) and a desktop never show it. The manifest says portrait.
// Run: node tests/portrait.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra
const gate = (p) => p.evaluate(() => { const e = document.querySelector('.rotate-gate'); if (!e) return null; const b = e.getBoundingClientRect(); return { w: b.width, h: b.height, text: e.textContent } })

async function open(b, view, touch, noApi) {
  const ctx = await b.newContext({ viewport: view, locale: 'he-IL', hasTouch: touch, isMobile: touch, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  // (Resizing a window that is in the native full screen is refused in headless Chromium: the preview here is the CSS one, which the page treats the same.)
  if (noApi) await ctx.addInitScript(() => { try { Element.prototype.requestFullscreen = undefined; Element.prototype.webkitRequestFullscreen = undefined } catch {} })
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
    // The manifest: upright (the beta's is the same file with its own name).
    {
      const p = await open(b, { width: 390, height: 844 }, true)
      const m = await p.evaluate(() => fetch(document.querySelector('link[rel=manifest]').href).then((r) => r.json()))
      if (m.orientation !== 'portrait') fail(`manifest orientation is ${m.orientation}`)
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
      await p.screenshot({ path: `${out}/phone-landscape-editor.png` })
      // Turned back: gone, the editor as it was (same node, same time, still paused).
      const t1 = await p.evaluate(() => document.querySelector('video').currentTime)
      await p.setViewportSize({ width: 390, height: 844 })
      await p.waitForTimeout(500)
      if (await gate(p)) fail('the screen stays after turning back')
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
    console.log('portrait: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
