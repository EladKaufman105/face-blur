// The calm editor on a phone (360x640 and 390x844, Hebrew and English): while the faces are searched for, the status strip is ONE row (spinner, the name,
// a big percentage, Cancel centred with a 48 px target) under the transport (which stays attached to the video); the Export waits quietly with its reason
// (its title, and a tap says it); the top bar's toggles show when they are on; after the detection a one-line snackbar at the bottom edge of the screen (never over the
// picture or the strip, and it moves nothing) says "Found N faces" with a one-word Undo, and goes by itself; the done screen has Download, Share (when it can) and the privacy reminder all in view
// without scrolling, with no site header.
// Run: node tests/calm.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const errors = []
  try {
    for (const lang of ['he', 'en']) for (const [w, h] of [[360, 640], [390, 844]]) {
      const tag = `${w}x${h} ${lang}`
      const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US' })
      const p = await ctx.newPage()
      p.on('pageerror', (e) => errors.push(e.message))
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l) } catch {} }, lang)
      await p.goto(url)
      await F.openEditor(p, video)
      await p.waitForTimeout(500)

      // The toggles show when they are on (aria-pressed and a visible state).

      await p.click('.status-on')
      await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
      // (The engine's own steps show no percent: the percent is read once the faces are being found.)
      await p.waitForSelector('.status-strip[data-task=faces]', { timeout: 60000 })
      // (The Export's fill fades to a quiet tone when it becomes disabled: read it when that is done.)
      await p.waitForTimeout(600)
      const s = await p.evaluate(() => {
        const st = document.querySelector('.status-strip'), r = st.getBoundingClientRect(), c = st.querySelector('.status-cancel').getBoundingClientRect(), tr = document.querySelector('.player > .transport').getBoundingClientRect(), v = document.querySelector('.player > .screen').getBoundingClientRect()
        const kids = [...st.children].map((e) => e.getBoundingClientRect())
        const ex = document.querySelector('.export-bar .btn.primary')
        const probe = document.createElement('i'); probe.style.background = 'var(--primary)'; document.body.appendChild(probe); const primaryBg = getComputedStyle(probe).backgroundColor; probe.remove()
        return { h: r.height, cancelH: c.height, mid: Math.abs((c.top + c.bottom) / 2 - (r.top + r.bottom) / 2), rows: new Set(kids.map((k) => Math.round(k.top + k.height / 2))).size, text: st.textContent, wider: document.documentElement.scrollWidth > innerWidth, strip: r.top, transportBottom: tr.bottom, transportTop: tr.top, videoBottom: v.bottom, exportDisabled: ex.getAttribute('aria-disabled') === 'true' && ex.getAttribute('aria-describedby') === 'export-why' && !!document.getElementById('export-why'), exportTitle: ex.title, bg: getComputedStyle(ex).backgroundColor, primaryBg, ring: getComputedStyle(ex).boxShadow }
      })
      console.log(tag, 'detecting', JSON.stringify(s))
      if (s.h > 52 || s.rows !== 1) fail(`${tag}: the detecting strip is not one row: ` + JSON.stringify(s))
      if (s.cancelH < 47.5 || s.mid > 1) fail(`${tag}: Cancel is not 48 px and centred: ` + JSON.stringify(s))
      if (/בסיום|finishes/.test(s.text)) fail(`${tag}: the strip still carries the export hint: ` + s.text)
      if (!/\d+%/.test(s.text)) fail(`${tag}: no percentage in the strip`)
      if (s.transportTop < s.videoBottom - 1 || s.transportTop > s.videoBottom + 60 || s.strip < s.transportBottom - 1) fail(`${tag}: the transport is not attached to the video, with the strip under it: ` + JSON.stringify(s))
      if (!s.exportDisabled || !s.exportTitle || s.bg === s.primaryBg || s.ring !== 'none') fail(`${tag}: the export while detecting is not blocked, quiet (no filled primary, no ring) and explained: ` + JSON.stringify(s))
      if (s.wider) fail(`${tag}: sideways scroll`)
      // A tap on the disabled export says why.
      const ex = await p.$eval('.export-bar .btn.primary', (e) => { const r = e.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2] })
      await p.touchscreen.tap(ex[0], ex[1])
      await p.waitForSelector('.toast', { timeout: 3000 }).catch(() => fail(`${tag}: a tap on the waiting export says nothing`))
      if (!(await p.textContent('.toast')).match(/זיהוי הפנים יסתיים|face detection finishes/)) fail(`${tag}: the reason: ` + (await p.textContent('.toast')))
      if ((await p.$eval('.export-bar .btn.primary', (e) => e.getAttribute('aria-disabled'))) !== 'true' || (await p.$('.export-sheet, .sheet-back'))) fail(`${tag}: the export opened while detecting`)
      if (w === 360) await p.screenshot({ path: `${out}/detecting_${lang}.png` })

      await F.waitDetected(p, 300000)
      // The snackbar (when faces were found): one line, under the video, "Found N faces" (no "more" after a first run), a one-word Undo of 48 px.
      const sn = await p.waitForSelector('.rerun-toast', { timeout: 5000 }).catch(() => null)
      if (!sn) fail(`${tag}: no snackbar after the first detection`)
      {
        const q = await p.evaluate(() => { const e = document.querySelector('.rerun-toast'), r = e.getBoundingClientRect(), v = document.querySelector('.view').getBoundingClientRect(), u = e.querySelector('.rerun-undo').getBoundingClientRect(), tx = e.querySelector('.snack-text'); return { top: r.top, h: r.height, videoBottom: v.bottom, stripBottom: document.querySelector('.status-strip').getBoundingClientRect().bottom, undoH: u.height, undoW: u.width, undoText: e.querySelector('.rerun-undo').textContent.trim(), text: tx.textContent.trim(), cut: tx.scrollWidth > tx.clientWidth, lines: Math.round(tx.getBoundingClientRect().height / parseFloat(getComputedStyle(tx).lineHeight)), mid: Math.abs((u.top + u.bottom) / 2 - (r.top + r.bottom) / 2) } })
        console.log(tag, 'snackbar', JSON.stringify(q))
        if (q.top < q.videoBottom - 1 || q.top < q.stripBottom - 1) fail(`${tag}: the snackbar is over the video or the strip: ` + JSON.stringify(q))
        if (q.h > 56 || q.lines !== 1 || q.cut) fail(`${tag}: the snackbar is not one line: ` + JSON.stringify(q))
        if (q.undoH < 47.5 || q.mid > 1.5 || !/^(בטל|Undo)$/.test(q.undoText)) fail(`${tag}: the Undo: ` + JSON.stringify(q))
        if (/נוספים|more/.test(q.text) || !/(נמצא|Found)/.test(q.text)) fail(`${tag}: the first detection's text: ` + q.text)
        if (w === 360) await p.screenshot({ path: `${out}/found_${lang}.png` })
        await p.waitForSelector('.rerun-toast', { state: 'detached', timeout: 12000 }).catch(() => fail(`${tag}: the snackbar stays`))
      }
      // The export is usable again and is the one filled button.
      const bg = await p.$eval('.export-bar .btn.primary', (e) => ({ off: e.disabled || e.getAttribute('aria-disabled') === 'true', bg: getComputedStyle(e).backgroundColor }))
      if (bg.off || bg.bg === 'rgba(0, 0, 0, 0)') fail(`${tag}: the export after detecting: ` + JSON.stringify(bg))
      // A toggle in the top bar's menu shows when it is on (a calm tint, no heavy ring).
      const tog = await p.$eval(await F.inMenu(p, '.blur-view'), (e) => ({ pressed: e.getAttribute('aria-pressed'), name: e.getAttribute('aria-label') })).catch(() => null)
      if (!tog) fail(`${tag}: no view toggle in the top bar after detecting`)
      {
        await F.tapMenu(p, '.blur-view')
        const on = await p.$eval(await F.inMenu(p, '.blur-view'), (e) => ({ pressed: e.getAttribute('aria-pressed'), bg: getComputedStyle(e).backgroundColor, shadow: getComputedStyle(e).boxShadow }))
        if (on.pressed === tog.pressed || (on.pressed === 'true' && on.bg === 'rgba(0, 0, 0, 0)')) fail(`${tag}: the view toggle has no visible on state: ` + JSON.stringify(on))
        if (on.shadow !== 'none') fail(`${tag}: the view toggle's on state is a ring: ` + JSON.stringify(on))
        await p.keyboard.press('Escape')
        // The ⋮ button carries a dot while the original view is on (the red badge on the video says it too).
        if (on.pressed === 'false' && !(await p.$('.top-more.dot'))) fail(`${tag}: no dot on the more button while the original is shown`)
        await F.tapMenu(p, '.blur-view')
      }

      // ---- the done screen: the actions and the reminder are in view without scrolling, and there is no site header
      await p.click('.export-bar .btn.primary')
      await p.click('.export-go')
      await p.waitForSelector('.result video, .card.error', { timeout: 600000 })
      if (await p.$('.card.error')) fail(`${tag}: the export failed`)
      await p.waitForTimeout(500)
      const d = await p.evaluate(() => {
        const r = (s) => { const e = document.querySelector(s); if (!e) return null; const x = e.getBoundingClientRect(); return { top: x.top, bottom: x.bottom, left: x.left, right: x.right, h: x.height, w: x.width } }
        return { dl: r('.download-btn'), share: r('.share-btn'), note: r('.review-note'), video: r('.result video'), header: document.querySelector('header.top') ? getComputedStyle(document.querySelector('header.top')).display : 'none', back: r('.done-back'), vh: innerHeight, vw: innerWidth, sideways: document.documentElement.scrollWidth > innerWidth, scrolls: document.documentElement.scrollHeight > innerHeight + 1, newVideo: r('.new-video') }
      })
      console.log(tag, 'done', JSON.stringify(d))
      const whole = (x) => x && x.top >= 0 && x.bottom <= d.vh && x.left >= 0 && x.right <= d.vw
      if (d.header !== 'none') fail(`${tag}: the site header is on the done screen`)
      if (!whole(d.dl) || d.dl.h < 55 || d.dl.w < d.vw - 40) fail(`${tag}: Download is not whole, big and full width: ` + JSON.stringify(d.dl))
      if (!whole(d.note)) fail(`${tag}: the privacy reminder is out of view: ` + JSON.stringify(d.note))
      if (d.share && !whole(d.share)) fail(`${tag}: Share is out of view`)
      if (!whole(d.back) || !whole(d.newVideo)) fail(`${tag}: back or new video out of view`)
      if (d.video.h > d.vh * 0.46) fail(`${tag}: the preview takes ${d.video.h} of ${d.vh}`)
      if (d.sideways || d.scrolls) fail(`${tag}: the done screen scrolls: ` + JSON.stringify(d))
      if (w === 360) await p.screenshot({ path: `${out}/done_${lang}.png` })
      await ctx.close()
    }
    // ---- the tool-sheet editor (sheet=1) with a reduced detection: the snackbar never covers the caveat row, the alert strip, the status strip or the picture
    for (const lang of ['he', 'en']) for (const [w, h] of [[360, 640], [390, 844]]) {
      const tag = `sheet=1 reduced ${w}x${h} ${lang}`
      const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US' })
      const p = await ctx.newPage()
      p.on('pageerror', (e) => errors.push(e.message))
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l) } catch {} }, lang)
      await p.goto(url + '&sheet=1&detect=yunet:1,side:640,rate:1.5,reduced:1')
      await F.openEditor(p, video)
      await p.waitForTimeout(500)
      await p.click('.status-on')
      await F.waitDetected(p, 300000)
      await p.waitForSelector('.rerun-toast', { timeout: 8000 }).catch(() => fail(`${tag}: no snackbar`))
      if (!(await p.$('.editor.tsheet'))) fail(`${tag}: not the tool-sheet editor`)
      await p.waitForSelector('.alert-row.detect-reduced', { timeout: 5000 }).catch(() => fail(`${tag}: no reduced row in the alert strip`))
      // (The snackbar finds its place a moment after it shows.)
      await p.waitForTimeout(600)
      const q = await p.evaluate(() => {
        const r = (e) => { if (!e) return null; const x = e.getBoundingClientRect(); return x.height > 0 ? { top: x.top, bottom: x.bottom, left: x.left, right: x.right } : null }
        const sn = r(document.querySelector('.rerun-toast'))
        const over = (a, b) => a && b && a.top < b.bottom - 0.5 && a.bottom > b.top + 0.5 && a.left < b.right - 0.5 && a.right > b.left + 0.5
        const things = { 'alert strip': '.alert-strip', 'reduced row': '.alert-row.detect-reduced', 'status strip': '.status-strip', 'video': '.view', 'orig badge': '.orig-badge', 'preview cover': '.preview-cover' }
        return { sn, hits: Object.entries(things).filter(([, s]) => [...document.querySelectorAll(s)].some((e) => over(sn, r(e)))).map(([n]) => n), vh: innerHeight }
      })
      console.log(tag, JSON.stringify(q))
      if (!q.sn || q.hits.length) fail(`${tag}: the snackbar covers ${q.hits.join(', ')}: ` + JSON.stringify(q))
      await ctx.close()
    }
    // ---- short screens, tool-sheet editor: detect, delete one face's blur, turn another person off, run again with Add. The snackbar (or the toast that stands in for it where there is
    // no room) covers neither the status strip, the hint, the picture nor an alert row, and the timeline is not under the alert strip.
    for (const lang of ['he', 'en']) for (const [w, h] of [[360, 560], [360, 500]]) {
      const tag = `sheet=1 add re-run ${w}x${h} ${lang}`
      const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US' })
      const p = await ctx.newPage()
      p.on('pageerror', (e) => errors.push(e.message))
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l) } catch {} }, lang)
      await p.goto(url + '&sheet=1')
      await F.openEditor(p, video)
      await p.waitForTimeout(500)
      await F.runDetect(p, { timeout: 300000 })
      await p.waitForSelector('.rerun-toast', { state: 'detached', timeout: 12000 }).catch(() => {})
      await F.openFaces(p)
      await p.click('.tl-face:not(.manual) >> nth=0')
      await p.click('.blur-delete')
      await p.waitForTimeout(400)
      await p.click('.faces .face >> nth=0')
      await p.waitForTimeout(400)
      // (On a 500 px screen the panel's button can sit under the groups bar: the tap is sent to the button itself.)
      await p.$eval('.rerun-open', (e) => e.click())
      await p.waitForSelector('.rerun-sheet')
      await p.click('.rerun-run')
      await p.waitForSelector('.rerun-ask', { timeout: 5000 }).then(async () => { await p.click('.opt-add'); await p.click('.rerun-ask-go') }).catch(() => {})
      await p.waitForSelector('.rerun-progress', { timeout: 20000 }).catch(() => {})
      await p.waitForFunction(() => !document.querySelector('.rerun-progress'), null, { timeout: 300000 })
      // Look at the screen for the snackbar's whole life (it comes, moves to its place, goes after 6 s): at every step nothing is covered.
      let seen = 0
      for (let i = 0; i < 16; i++) {
        const q = await p.evaluate(() => {
          const r = (e) => { const x = e.getBoundingClientRect(); return x.height > 0 ? { top: x.top, bottom: x.bottom, left: x.left, right: x.right } : null }
          const sn = document.querySelector('.rerun-toast'), snr = sn ? r(sn) : null
          const over = (a, b) => a && b && a.top < b.bottom - 0.5 && a.bottom > b.top + 0.5 && a.left < b.right - 0.5 && a.right > b.left + 0.5
          const sel = '.status-strip, .first-hint, .view, .view .orig-badge, .view .preview-cover, .view .preview-stalled, .alert-strip, .alert-row'
          const hits = snr ? [...document.querySelectorAll(sel)].filter((e) => over(snr, r(e))).map((e) => e.className.toString().split(' ').slice(0, 2).join('.')) : []
          const tl = document.querySelector('.player > .tl'), al = document.querySelector('.editor.tsheet > .alert-strip')
          const tlr = tl && r(tl), alr = al && r(al)
          return { snack: !!snr, hits, tlUnderAlert: !!(tlr && alr && tlr.bottom > alr.top + 0.5), state: document.querySelector('.status-strip')?.dataset.state }
        })
        if (q.snack) seen++
        if (q.hits.length) fail(`${tag}: the snackbar covers ${q.hits.join(', ')}: ` + JSON.stringify(q))
        if (q.tlUnderAlert) fail(`${tag}: the timeline is under the alert strip: ` + JSON.stringify(q))
        if (q.snack && seen === 1 && w === 360 && h === 560) await p.screenshot({ path: `${out}/addrerun_${w}x${h}_${lang}.png` })
        await p.waitForTimeout(450)
      }
      console.log(tag, 'snackbar seen in', seen, 'looks')
      await ctx.close()
    }
    if (errors.length) fail('page errors: ' + errors.join(' | '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
