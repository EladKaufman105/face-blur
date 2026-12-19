// The phone editor's round-2 fixes (owner's test of the beta, docs/parity.md "Editor: phone tool sheet"), flag on, in Hebrew, with a 9:16 clip,
// at 320x568, 360x640, 390x844, 412x915 and 430x932:
//  - the editor fills the window and nothing scrolls the page (not by script either), sideways or up and down, at every snap;
//  - the top bar fits: five buttons (back, undo, redo, more, export), every one whole inside the bar (none cut at an edge, 40 px at least) and the Export button is there;
//  - one gutter: the top bar, the video, the transport, the timeline, the alert strip, the sheet and its groups share their left and right edges;
//  - with only the timeline showing (the sheet at peek, nothing open) the video takes the free room (at least 45% of the window at 390x844), the timeline is
//    only as tall as its rows need (at most 150 px), and nothing but the strip's own row is between the timeline and the sheet;
//  - the reduced-detection notice is a line of the alert strip, never a box over the video (no `.detect-pills`), and it opens to its text and, closed, leaves nothing (no chip);
//  - the safe zone's overlay is the video's own rectangle (not the stage's) with the 9:16 video pillarboxed in a wider stage, for every platform.
// Run: node tests/sheet2.cjs <url> <9:16 video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const q = (extra) => pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2,reduced:1' + extra
const SIZES = [[320, 568], [360, 640], [390, 844], [412, 915], [430, 932]]

async function open(b, [w, h]) {
  const ctx = await b.newContext({ viewport: { width: w, height: h }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2 })
  await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
  const p = await ctx.newPage()
  await p.goto(q('&sheet=1'))
  await p.waitForTimeout(800)
  await F.startBlur(p, video)
  await p.waitForSelector('.editor .tabs, .mark-by-hand', { timeout: 120000 })
  if (await p.$('.mark-by-hand')) await p.click('.mark-by-hand')
  await p.waitForSelector('.editor .tabs', { timeout: 30000 })
  await p.waitForTimeout(1000)
  if (await p.$('.panel-done')) { await p.click('.panel-done'); await p.waitForTimeout(700) }
  return p
}
const rect = (p, sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { l: b.left, r: b.right, t: b.top, b: b.bottom, w: b.width, h: b.height } }, sel)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    for (const [w, h] of SIZES) {
      const tag = `${w}x${h}`
      const p = await open(b, [w, h])
      // --- no page scroll, at peek, half and full, with the sheet open on every group
      const noScroll = async (what) => {
        await p.evaluate(() => { window.scrollTo(100, 500); document.documentElement.scrollTop = 500; document.body.scrollTop = 500 })
        const m = await p.evaluate(() => ({ sx: scrollX, sy: scrollY, sw: document.documentElement.scrollWidth, sh: document.documentElement.scrollHeight, vw: innerWidth, vh: innerHeight, ov: getComputedStyle(document.documentElement).overflow }))
        if (m.sx !== 0 || m.sy !== 0 || m.sw > m.vw || m.sh > m.vh + 0.5) fail(`${tag} ${what}: the page scrolls ${JSON.stringify(m)}`)
      }
      await noScroll('peek')
      // --- the top bar fits
      const bar = await rect(p, '.player > .top-row')
      const btns = await p.evaluate(() => [...document.querySelectorAll('.player > .top-row button')].map((e) => { const b = e.getBoundingClientRect(); return { l: b.left, r: b.right, w: b.width, h: b.height, cls: e.className } }))
      if (btns.length !== 5) fail(`${tag}: the top bar has ${btns.length} buttons (back, undo, redo, more, export): ${btns.map((x) => x.cls).join(' | ')}`)
      for (const x of btns) {
        if (x.l < bar.l - 0.5 || x.r > bar.r + 0.5 || x.l < -0.5 || x.r > w + 0.5) fail(`${tag}: a top bar button is cut off (${x.cls}: ${x.l.toFixed(1)}..${x.r.toFixed(1)} of ${bar.l}..${bar.r})`)
        if (x.w < 40 || x.h < 40) fail(`${tag}: a top bar button is too small (${x.cls}: ${x.w.toFixed(1)} x ${x.h.toFixed(1)})`)
      }
      if (!(await p.$('.top-row .btn.primary'))) fail(`${tag}: no Export button in the bar`)
      // --- one gutter
      const edges = {}
      for (const sel of ['.player > .top-row', '.player > .screen', '.player > .transport', '.player > .tl', '.editor > .side', '.ts-groups .tabs']) edges[sel] = await rect(p, sel)
      const alert = await rect(p, '.editor > .alert-strip')
      if (alert) edges['.alert-strip'] = alert
      const ed = await rect(p, '.editor')
      for (const [sel, r] of Object.entries(edges)) {
        if (!r) fail(`${tag}: ${sel} is missing`)
        if (Math.abs(r.l - ed.l) > 0.6 || Math.abs(r.r - ed.r) > 0.6) fail(`${tag}: ${sel} has its own side margin (${r.l.toFixed(1)}..${r.r.toFixed(1)}, the editor ${ed.l.toFixed(1)}..${ed.r.toFixed(1)})`)
      }
      // --- the video takes the free room at peek
      const v = await rect(p, '.player > .screen'), tl = await rect(p, '.player > .tl'), side = await rect(p, '.editor > .side'), tr = await rect(p, '.player > .transport')
      if (tl.h > 150.5) fail(`${tag}: the timeline is ${tl.h} px (at most 150)`)
      const below = (alert ? alert.t : side.t) - tl.b
      if (below > 8) fail(`${tag}: ${below.toFixed(1)} px of nothing under the timeline`)
      if (tr.b > tl.t + 0.5 || v.b > tr.t + 0.5) fail(`${tag}: the stage overlaps itself`)
      const share = v.h / h
      console.log(tag, 'peek', JSON.stringify({ video: Math.round(v.h), share: share.toFixed(2), tl: Math.round(tl.h), alert: alert ? Math.round(alert.h) : 0, sheet: Math.round(side.h) }))
      if (h >= 800 && share < 0.45) fail(`${tag}: the video is ${(share * 100).toFixed(0)}% of the window with only the timeline showing (at least 45%)`)
      // (The status strip under the video takes 44 px: on the smallest screen (under 600 px tall) the video may be a quarter of the window.)
      if (h < 800 && share < (h < 600 ? 0.24 : 0.3)) fail(`${tag}: the video is ${(share * 100).toFixed(0)}% of the window (at least ${h < 600 ? 24 : 30}%)`)
      // --- the reduced notice is a line of the strip, not a box on the video
      if (await p.$('.detect-pills')) fail(`${tag}: the reduced notice is a box over the video`)
      const row = await rect(p, '.alert-row.detect-reduced')
      if (!row) fail(`${tag}: no reduced-detection line in the alert strip`)
      if (row.t < v.b - 0.5) fail(`${tag}: the reduced-detection line is over the video`)
      // One line (the title and what to do), said once: what happened is under the chevron and is not the line again; a close button (48 wide) closes it for good (no chip).
      const txt = await p.$eval('.alert-row.detect-reduced', (e) => ({ line: e.querySelector('.alert-text')?.textContent.trim(), chev: !!e.querySelector('.alert-chev'), x: e.querySelector('.alert-x')?.getBoundingClientRect().width, label: e.querySelector('.alert-x')?.getAttribute('aria-label'), h: e.getBoundingClientRect().height }))
      if (!txt.line.startsWith('זיהוי חלקי') || !txt.chev || !(txt.x >= 47.5) || txt.label !== 'סגור' || txt.h > 44.5) fail(`${tag}: the reduced notice: ${JSON.stringify(txt)}`)
      await p.click('.alert-row.detect-reduced .alert-line'); await p.waitForTimeout(300)
      const why = await p.$eval('.alert-row.detect-reduced .alert-more', (e) => e.textContent)
      if (!why.includes('פחות פריימים') || why.includes('בדקו שכל הפנים')) fail(`${tag}: the line opens to: ${why}`)
      await p.click('.alert-row.detect-reduced .alert-line'); await p.waitForTimeout(200)
      await p.click('.alert-row.detect-reduced .alert-x'); await p.waitForTimeout(300)
      if (await p.$('.alert-row.detect-reduced, .alert-chip, .detect-chip')) fail(`${tag}: closing the notice left a line or a chip`)
      if (await p.evaluate(() => /חלקי/.test(document.querySelector('.status-strip')?.textContent ?? ''))) fail(`${tag}: the status strip says the caveat again after it was closed`)
      // --- the snaps do not scroll the page
      for (const g of ['subs', 'faces']) {
        await p.click(`.tabs button[data-g=${g}]`); await p.waitForTimeout(500)
        await noScroll(g + ' half')
        if (await p.isEnabled('.ts-bigger')) { await p.click('.ts-bigger'); await p.waitForTimeout(500); await noScroll(g + ' full') }
        const gb = await rect(p, '.editor > .side'), vb = await rect(p, '.player > .screen')
        if (vb.h < Math.max(140, 0.2 * h) - 1 && h >= 600) fail(`${tag} ${g}: the video is ${vb.h} px at its smallest`)
        if (gb.b > h + 0.5) fail(`${tag} ${g}: the sheet is off the screen`)
        await p.click('.panel-done'); await p.waitForTimeout(600)
      }
      // --- the safe zone: the overlay is the video's rectangle, in a wider stage
      if (w >= 360) {
        await F.tapMenu(p, '.safe-toggle'); await p.waitForTimeout(500)
        for (const pl of ['tiktok', 'reels', 'shorts']) {
          await p.click(`.safe-seg[data-platform=${pl}]`); await p.waitForTimeout(600)
          const m = await p.evaluate(() => { const r = (e) => { const b = e.getBoundingClientRect(); return { l: b.left, t: b.top, w: b.width, h: b.height } }; const cv = document.querySelectorAll('.view canvas'); return { screen: r(document.querySelector('.screen')), view: r(document.querySelector('.view')), layer: r(cv[cv.length - 1]), video: (() => { const e = document.querySelector('.screen video'); return e ? r(e) : null })() } })
          if (Math.abs(m.layer.l - m.view.l) > 1 || Math.abs(m.layer.w - m.view.w) > 1 || Math.abs(m.layer.t - m.view.t) > 1 || Math.abs(m.layer.h - m.view.h) > 1) fail(`${tag} ${pl}: the overlay is not the video's rectangle ${JSON.stringify(m)}`)
          // 9:16 in a stage that is wider than that: pillarboxed, the overlay as wide as the picture and not the stage
          const ratio = m.view.w / m.view.h
          if (Math.abs(ratio - 9 / 16) > 0.02) fail(`${tag} ${pl}: the video's rectangle is not 9:16 (${ratio.toFixed(3)})`)
          if (m.screen.w > m.view.w * 1.1 && m.layer.w > m.screen.w * 0.9) fail(`${tag} ${pl}: the overlay is as wide as the stage (${m.layer.w} of ${m.screen.w}), not the picture (${m.view.w})`)
        }
        await p.screenshot({ path: `${out}/safe-${tag}.png` })
        await F.tapMenu(p, '.safe-toggle'); await p.waitForTimeout(200)
      }
      await p.screenshot({ path: `${out}/peek-${tag}.png` })
      await p.context().close()
    }
    console.log('OK')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
