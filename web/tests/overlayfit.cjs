// The blur outlines and every overlay follow the displayed video's rectangle when the stage changes size (owner's test of 2.1.0-beta.46: the outlines stayed at the
// old size and place when the video area shrank). Phone tool sheet, 390x844, a 9:16 clip pillarboxed in the stage: while the sheet opens and closes, a blur is
// selected (its bar takes room) and the safe zone is on, every animation frame, the three layers (the frame, the outlines, the subtitles / safe zone) must be exactly
// the video's rectangle (`.view`), that rectangle inside the stage (`.screen`), centred, at the clip's proportions. Then, with the stage and picture made loud,
// the layers' boxes are checked not to reach beyond the rectangle and the rectangle to clip (overflow hidden). (The pixels of the canvases are not read here, and the
// safe zone's width-dependent redraw is not asserted: it is one dependency in the redraw's effect.)
// Run: node tests/overlayfit.cjs <url> <9:16 video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2 })
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    const p = await ctx.newPage()
    const errs = []
    p.on('pageerror', (e) => errs.push(e.message))
    await p.goto(q('&sheet=1'))
    await p.waitForTimeout(800)
    await F.startBlur(p, video)
    await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
    if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.waitForTimeout(1000)
    if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
    // Watch every animation frame.
    await p.evaluate(() => {
      window.__bad = []
      window.__n = 0
      const r = (e) => e.getBoundingClientRect()
      const tick = () => {
        const v = document.querySelector('.player > .screen .view'), sc = document.querySelector('.player > .screen')
        if (v && sc) {
          window.__n++
          const vb = r(v), sb = r(sc)
          const cvs = [...v.querySelectorAll('canvas')].map(r)
          if (cvs.length !== 3) window.__bad.push('layers ' + cvs.length)
          for (const c of cvs) if (Math.abs(c.left - vb.left) > 0.6 || Math.abs(c.top - vb.top) > 0.6 || Math.abs(c.width - vb.width) > 0.6 || Math.abs(c.height - vb.height) > 0.6) window.__bad.push(['layer', c.left, c.top, c.width, c.height, 'view', vb.left, vb.top, vb.width, vb.height].join(' '))
          if (vb.left < sb.left - 0.6 || vb.right > sb.right + 0.6 || vb.top < sb.top - 0.6 || vb.bottom > sb.bottom + 0.6) window.__bad.push('view outside the stage ' + [vb.left, vb.top, vb.right, vb.bottom, sb.left, sb.top, sb.right, sb.bottom].join(' '))
          if (Math.abs((vb.left + vb.right) / 2 - (sb.left + sb.right) / 2) > 1.2 || Math.abs((vb.top + vb.bottom) / 2 - (sb.top + sb.bottom) / 2) > 1.2) window.__bad.push('view not centred')
          const cv = v.querySelector('canvas')
          if (Math.abs(vb.width / vb.height - cv.width / cv.height) > 0.02) window.__bad.push('proportions ' + vb.width / vb.height + ' ' + cv.width / cv.height)
        }
        requestAnimationFrame(tick)
      }
      requestAnimationFrame(tick)
    })
    const sizes = []
    const stage = async (what) => { const s = await p.evaluate(() => { const b = document.querySelector('.player > .screen').getBoundingClientRect(); return [b.width, b.height] }); sizes.push([what, ...s.map(Math.round)]); return s }
    await stage('start')
    await p.screenshot({ path: `${out}/1-peek.png` })
    // The sheet opens (a group) and closes (the same group again): the stage's height changes.
    await p.click('.tabs button[data-g=edit]'); await p.waitForTimeout(150); await stage('sheet opening'); await p.waitForTimeout(800); await stage('sheet open')
    await p.screenshot({ path: `${out}/2-sheet-open.png` })
    await p.click('.tabs button[data-g=edit]'); await p.waitForTimeout(150); await stage('sheet closing'); await p.waitForTimeout(800); await stage('sheet closed')
    // The safe zone on, and a blur selected (its bar takes room under the timeline).
    await p.click('.top-more')
    const hasGuides = !!(await p.$('.top-menu .safe-toggle'))
    await p.keyboard.press('Escape')
    if (hasGuides) { await F.tapMenu(p, '.safe-toggle'); await p.waitForTimeout(400) }
    const face = await p.$('.tl-face')
    if (face) { await face.click(); await p.waitForTimeout(150); await stage('bar coming'); await p.waitForTimeout(800); await stage('bar there'); await p.screenshot({ path: `${out}/3-blur-selected.png` }) }
    await p.keyboard.press('Escape'); await p.waitForTimeout(800); await stage('bar gone')
    const res = await p.evaluate(() => ({ bad: window.__bad.slice(0, 5), n: window.__n }))
    console.log('frames watched', res.n, 'stage sizes', JSON.stringify(sizes))
    if (res.n < 30) fail('too few frames watched: ' + res.n)
    if (res.bad.length) fail('an overlay is not the video rectangle: ' + res.bad.join(' | '))
    const hs = new Set(sizes.map((s) => s[2]))
    if (hs.size < 3) fail('the stage never changed size in this test: ' + JSON.stringify(sizes))
    // Pixels: loud stage and picture; nothing drawn by the layers outside the video's rectangle.
    await p.addStyleTag({ content: '.screen { background: #0f0 !important } .view { background: #202020 !important }' })
    await p.waitForTimeout(300)
    const leak = await p.evaluate(() => {
      const v = document.querySelector('.player > .screen .view')
      const vb = v.getBoundingClientRect()
      return [...v.querySelectorAll('canvas')].map((c) => { const b = c.getBoundingClientRect(); return b.left < vb.left - 0.6 || b.top < vb.top - 0.6 || b.right > vb.right + 0.6 || b.bottom > vb.bottom + 0.6 })
    })
    if (leak.some(Boolean)) fail('a layer reaches beyond the video rectangle')
    const clip = await p.evaluate(() => getComputedStyle(document.querySelector('.player > .screen .view')).overflow)
    if (clip !== 'hidden') fail('the video rectangle does not clip (overflow ' + clip + ')')
    await p.screenshot({ path: `${out}/4-loud-stage.png` })
    if (errs.length) fail('page errors ' + errs.join('; '))
    console.log('ok')
  } finally { await b.close() }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
