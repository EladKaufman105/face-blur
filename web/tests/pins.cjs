// Privacy pins on a phone, in Hebrew and English, at 360x640, 390x844 and 412x915: what the person must see is never
// scrolled away or pushed off the screen.
//  - the export sheet: the no-blur warning, the gates (lost bleeps, a subtitle that may show a bleeped word) and the Export
//    button are in the sheet's footer, inside the viewport, not in the scroll;
//  - the editor's alert cards (bleeps lost, a subtitle that may show a bleeped word, a failed sound step) stacked at once never push the video,
//    the panel or the bar of groups off the screen (nothing over anything else, nothing scrolls the page);
//  - the detection notices (fast, reduced) are pills on the video's top edge, inside the video, never over the timeline.
// The alert cards and the footer's gate lines are copies of the app's own markup put in the page (the states that make them,
// a bleep over edited subtitles, a failed voice change, are the flows of maskwarn.cjs, cues.cjs and soundfail.cjs); the layout is what is tested.
// Run: node tests/pins.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const SIZES = [[360, 640], [390, 844], [412, 915]]
const TEXT = {
  he: {
    lost: '3 מילים מצופצפות לא נמצאו בכתוביות החדשות, ולכן הן לא מצופצפות. בטל את הפעולה או צפצף אותן שוב.',
    mask: 'ב-3 כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.',
    sound: 'שינוי הקול נכשל, ולכן אי אפשר לייצא (כדי שהקול המקורי לא יישמר בטעות)',
    lostNote: '3 מילים מצופצפות לא נמצאו בכתוביות החדשות ולא יצופצפו',
    maskNote: 'ב-3 כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן, וסמן כדי לייצא בכל זאת.',
    none: 'אף אחד',
  },
  en: {
    lost: '3 bleeped words were not found in the new subtitles, so they are not bleeped. Undo, or bleep them again.',
    mask: 'In 3 subtitles a word that may be the bleeped word is shown, so it may be visible. Check them: fix the text, or bleep the word again.',
    sound: 'The voice change failed, so exporting is blocked (so the original voice is never exported by mistake)',
    lostNote: '3 bleeped words were not found in the new subtitles and will not be bleeped',
    maskNote: 'In 3 subtitles a word that may be the bleeped word is shown, so it may be visible. Check them, and tick to export anyway.',
    none: 'None',
  },
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const logs = []
  const fail = (m) => { throw new Error(m) }
  let p
  try {
    for (const lang of ['he', 'en']) {
      const T = TEXT[lang]
      p = await (await b.newContext({ viewport: { width: 360, height: 640 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US' })).newPage()
      p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url)
      // Fast detection: its notice (and, on a slow runner, the reduced one) shows over the video for as long as the editor is open.
      await p.setInputFiles('.hero input[type=file]', video)
      await p.waitForSelector('.ready')
      await p.waitForFunction(() => document.querySelectorAll('.info-chip').length === 3, null, { timeout: 30000 })
      if (!(await p.$('.detect-controls'))) await p.click('.blur-settings')
      await p.click('.detect-mode .mode-fast')
      await p.click('.blur-faces')
      await p.waitForSelector('.editor .tabs', { timeout: 600000 })
      await p.waitForSelector('.detect-pills', { timeout: 5000 }).catch(() => fail(`${lang}: no detection notice over the video`))

      const rect = (sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, vis: getComputedStyle(e).visibility !== 'hidden' && r.height > 0 } }, sel)
      const inView = (r, what, vh, vw) => { if (!r) fail(what + ': missing'); if (r.top < -0.5 || r.bottom > vh + 0.5 || r.left < -0.5 || r.right > vw + 0.5) fail(`${what}: outside the viewport (${Math.round(r.top)}..${Math.round(r.bottom)} of ${vh}, ${Math.round(r.left)}..${Math.round(r.right)} of ${vw})`) }
      const cards = (T) => [
        `<div class="lost-bleeps card confirm" role="alert"><p class="small" style="margin:0">${T.lost}</p><div class="row"><button class="btn ghost small-btn">OK</button></div></div>`,
        `<div class="mask-warn card confirm" role="alert"><p class="small" style="margin:0">${T.mask}</p><div class="row"><button class="btn tonal small-btn mask-warn-go">Go</button></div></div>`,
        `<div class="sound-error card" role="alert" data-hard="1"><p class="small" style="margin:0">${T.sound}</p><div class="row" style="gap:8px;flex-wrap:wrap"><button class="btn tonal sound-retry">Retry</button><button class="btn ghost sound-drop">Drop</button></div></div>`,
      ]
      const setAlerts = (html) => p.evaluate((html) => {
        document.querySelectorAll('.inj-alert').forEach((e) => e.remove())
        const side = document.querySelector('.side')
        for (const h of html) { const d = document.createElement('div'); d.innerHTML = h; const e = d.firstElementChild; e.classList.add('inj-alert'); side.appendChild(e) }
      }, html)
      const openPanel = async (open) => {
        const isOpen = !!(await p.$('.panel:not([hidden])'))
        if (open && !isOpen) await p.click('.tabs button[data-g=faces]')
        if (!open && isOpen) await p.click('.panel-close')
        await p.waitForTimeout(250)
      }

      for (const [w, h] of SIZES) {
        const tag = `${lang} ${w}x${h}`
        await p.setViewportSize({ width: w, height: h })
        await p.waitForTimeout(300)
        for (const panelOpen of [true, false]) {
          await openPanel(panelOpen)
          const what = `${tag} ${panelOpen ? 'panel open' : 'timeline'}`

          // 1. The detection notices: inside the video, the timeline (when it shows) below them.
          const pills = await rect('.detect-pills'), screen = await rect('.screen'), tl = await rect('.tl')
          if (!pills || !screen) fail(`${what}: no notice or no video`)
          if (pills.top < screen.top - 1 || pills.bottom > screen.bottom + 1) fail(`${what}: the notice (${Math.round(pills.top)}..${Math.round(pills.bottom)}) is not on the video (${Math.round(screen.top)}..${Math.round(screen.bottom)})`)
          if (!panelOpen && tl && tl.vis && pills.bottom > tl.top + 1) fail(`${what}: the notice is over the timeline`)
          if (!panelOpen && tl && tl.vis && screen.bottom > tl.top + 1) fail(`${what}: the video overlaps the timeline`)

          // 2. The alert cards, all three at once: nothing off the screen, nothing over anything else, the page does not scroll.
          await setAlerts(cards(T))
          await p.waitForTimeout(250)
          const q = await p.evaluate(() => {
            const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, vis: getComputedStyle(e).visibility !== 'hidden' && b.height > 0 } }
            return { vh: innerHeight, vw: innerWidth, screen: r('.screen'), transport: r('.transport'), tl: r('.tl'), panel: r('.panel:not([hidden])'), tabs: r('.side > .tabs'), cards: [...document.querySelectorAll('.inj-alert')].map((e) => { const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right } }), scrollH: document.documentElement.scrollHeight, scrollW: document.documentElement.scrollWidth }
          })
          const aw = `${what} with the three alert cards`
          if (q.scrollH > q.vh + 1 || q.scrollW > q.vw + 1) fail(`${aw}: the page scrolls (${q.scrollW}x${q.scrollH} in ${q.vw}x${q.vh})`)
          inView(q.tabs, aw + ': the bar of groups', q.vh, q.vw)
          inView(q.screen, aw + ': the video', q.vh, q.vw)
          if (q.screen.bottom - q.screen.top < 40) fail(`${aw}: the video is ${Math.round(q.screen.bottom - q.screen.top)} px tall`)
          for (const [i, c] of q.cards.entries()) inView(c, `${aw}: card ${i + 1}`, q.vh, q.vw)
          const first = q.cards[0], last = q.cards[q.cards.length - 1]
          if (first.top < q.transport.bottom - 1) fail(`${aw}: the cards are over the transport (${Math.round(first.top)} < ${Math.round(q.transport.bottom)})`)
          if (last.bottom > q.tabs.top + 1) fail(`${aw}: the cards are over the bar of groups`)
          if (panelOpen) {
            inView(q.panel, aw + ': the panel', q.vh, q.vw)
            if (q.panel.bottom - q.panel.top < 80) fail(`${aw}: the panel is ${Math.round(q.panel.bottom - q.panel.top)} px tall`)
            if (q.panel.top < last.bottom - 1 || q.panel.bottom > q.tabs.top + 1) fail(`${aw}: the panel overlaps a card or the bar of groups`)
          } else {
            inView(q.tl, aw + ': the timeline', q.vh, q.vw)
            if (q.tl.bottom - q.tl.top < 90) fail(`${aw}: the timeline is ${Math.round(q.tl.bottom - q.tl.top)} px tall`)
            if (q.tl.bottom > first.top + 1) fail(`${aw}: the timeline overlaps the cards`)
          }
          if (w === 360 && panelOpen) await p.screenshot({ path: `${out}/${lang}_${w}x${h}_alerts.png` })
          await setAlerts([])
        }

        // 3. The export sheet: the warning, the gates and the button inside the viewport, in the footer and not in the scroll.
        await openPanel(true)
        await p.click(`.panel .actions .btn:has-text("${T.none}")`)
        await p.click('.export-bar .btn.primary')
        await p.waitForSelector('.export-sheet')
        await p.evaluate((T) => {
          const foot = document.querySelector('.export-foot')
          const lost = document.createElement('p'); lost.className = 'small lost-note inj'; lost.style.cssText = 'margin:0;color:var(--primary)'; lost.textContent = T.lostNote
          const mask = document.createElement('label'); mask.className = 'small mask-warn-note confirm inj'; mask.style.cssText = 'margin:0;display:flex;gap:8px;align-items:flex-start'
          mask.innerHTML = '<input type="checkbox" class="mask-warn-ok"><span></span>'; mask.querySelector('span').textContent = T.maskNote
          foot.prepend(mask); foot.prepend(lost)
        }, T)
        await p.waitForTimeout(250)
        const e = await p.evaluate(() => {
          const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right } }
          const body = document.querySelector('.export-sheet .sheet-body')
          return { vh: innerHeight, vw: innerWidth, warn: r('.no-blur-warning'), go: r('.export-go'), lost: r('.lost-note'), mask: r('.mask-warn-note'), sheet: r('.export-sheet'), body: r('.export-sheet .sheet-body'),
            inBody: ['.no-blur-warning', '.export-go', '.lost-note', '.mask-warn-note'].filter((s) => body.contains(document.querySelector(s))), bodyScrolls: body.scrollHeight > body.clientHeight + 1 }
        })
        const ew = `${tag} export sheet`
        if (e.inBody.length) fail(`${ew}: ${e.inBody.join(', ')} are in the scrolling body, not the footer`)
        for (const k of ['warn', 'go', 'lost', 'mask']) inView(e[k], `${ew}: ${k}`, e.vh, e.vw)
        if (!(e.lost.bottom <= e.mask.top + 1 && e.mask.bottom <= e.warn.top + 1 && e.warn.bottom <= e.go.top + 1)) fail(`${ew}: the footer's lines overlap`)
        if (e.body && e.body.bottom > e.lost.top + 1) fail(`${ew}: the options' scroll reaches into the footer`)
        if (e.body.bottom - e.body.top < 100) fail(`${ew}: the options keep only ${Math.round(e.body.bottom - e.body.top)} px`)
        if (w === 360) await p.screenshot({ path: `${out}/${lang}_${w}x${h}_export.png` })
        await p.press('body', 'Escape')
        await p.waitForSelector('.export-sheet', { state: 'detached' })
        await p.click(`.panel .actions .btn:has-text("${lang === 'he' ? 'הכל' : 'All'}")`)
        console.log('ok  ', tag)
      }
      await p.context().close()
    }
    console.log('PASS')
  } catch (e) {
    if (p) await p.screenshot({ path: `${out}/failure.png` }).catch(() => {})
    console.log(logs.filter((l) => !/adapters|GL Driver/.test(l)).slice(-10).join('\n'))
    console.error('FAIL', e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
