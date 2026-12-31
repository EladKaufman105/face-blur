// Privacy pins on a phone, in Hebrew and English, at 360x640, 390x844, 412x915 and 360x560: what the person must see is never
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
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
// The last two: the smallest phone with only one of the two detection caveats (a fast machine has no "reduced" one, a slow one has both): the cards must fit with each alone too.
const SIZES = [[360, 640], [390, 844], [412, 915], [360, 560], [360, 560, 'fast only'], [360, 560, 'reduced only'],
  // The same with a strip that is not the quiet one (a face turned off in the Faces panel: "check", or "blocked" with one person; never data-low): the strip, both caveat lines, the timeline and the cards at once.
  [360, 560, 'reduced only', 'strip'], [360, 560, 'both', 'strip'], [360, 560, 'fast only', 'strip'], [360, 640, 'both', 'strip'], [360, 640, 'fast only', 'strip'], [360, 640, 'reduced only', 'strip'],
  // The same on the taller phones with both caveats (a slow machine shows both: this is what CI's runner shows, a fast one shows one).
  [390, 844, 'both'], [390, 844, 'both', 'strip'], [412, 915, 'both'], [412, 915, 'both', 'strip'], [360, 640, 'both'],
  // And with every line of text wider (a fallback font wider than the app's, as on a machine without it): the layout must not depend on how many lines the font makes of a text.
  [390, 844, 'both', '', 'wide'], [390, 844, 'both', 'strip', 'wide'], [412, 915, 'both', '', 'wide'],
  // The heights between 641 and 800 (a phone's usual screen less the browser's bars), both caveats, with and without the strip, with the panel and with the timeline.
  [360, 660, 'both'], [360, 660, 'both', 'strip'], [375, 667, 'both'], [375, 667, 'both', 'strip'], [360, 700, 'both'], [360, 740, 'both'], [360, 740, 'both', 'strip'], [360, 800, 'both'],
  // The same with the text scaled to 130% (the phone's large-text setting: 13 px becomes 17 px).
  [360, 740, 'both', '', 'big'], [390, 844, 'both', '', 'big'], [390, 844, 'both', 'strip', 'big'], [412, 915, 'both', '', 'big'], [360, 640, 'both', '', 'big'], [360, 640, 'both', 'strip', 'big'], [360, 560, 'both', '', 'big']]
const TEXT = {
  he: {
    lost: '3 מילים מצופצפות לא נמצאו בכתוביות החדשות, ולכן הן לא מצופצפות. בטל את הפעולה או צפצף אותן שוב.',
    mask: 'ב-3 כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן: תקן את הטקסט, או צפצף את המילה שוב.',
    sound: 'שינוי הקול נכשל, ולכן אי אפשר לייצא (כדי שהקול המקורי לא יישמר בטעות)',
    lostNote: '3 מילים מצופצפות לא נמצאו בכתוביות החדשות ולא יצופצפו',
    maskNote: 'ב-3 כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותן, וסמן כדי לייצא בכל זאת.',
    none: 'אף אחד',
    ok: 'הבנתי', go: 'עבור לכתובית', retry: 'נסה שוב', drop: 'הסר את שינוי הקול', tpl: 'מחיל את התבנית…', step: 'מעבד את הסאונד', cancel: 'ביטול',
  },
  en: {
    lost: '3 bleeped words were not found in the new subtitles, so they are not bleeped. Undo, or bleep them again.',
    mask: 'In 3 subtitles a word that may be the bleeped word is shown, so it may be visible. Check them: fix the text, or bleep the word again.',
    sound: 'The voice change failed, so exporting is blocked (so the original voice is never exported by mistake)',
    lostNote: '3 bleeped words were not found in the new subtitles and will not be bleeped',
    maskNote: 'In 3 subtitles a word that may be the bleeped word is shown, so it may be visible. Check them, and tick to export anyway.',
    none: 'None',
    ok: 'Got it', go: 'Go to the subtitle', retry: 'Try again', drop: 'Remove the voice change', tpl: 'Applying template…', step: 'Processing the sound', cancel: 'Cancel',
  },
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const logs = []
  // (PINS_SOFT=1: a development run that lists every failure instead of stopping at the first.)
  const fail = (m) => { if (process.env.PINS_SOFT) { console.log('SOFT ' + m.slice(0, 400)); return } throw new Error(m) }
  let p
  try {
    for (const lang of ['he', 'en']) {
      const T = TEXT[lang]
      p = await (await b.newContext({ viewport: { width: 360, height: 640 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US' })).newPage()
      p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(url)
      // Fast detection: its notice (and, on a slow runner, the reduced one) shows over the video for as long as the editor is open.
      await F.openEditor(p, video)
      await F.chooseDetect(p, { mode: 'fast' })
      await p.click('.detect-faces')
      await F.waitDetected(p, 600000)
      await p.waitForSelector('.detect-fast, .detect-reduced', { timeout: 5000 }).catch(() => fail(`${lang}: no detection notice under the video`))

      const rect = (sel) => p.evaluate((s) => { const e = document.querySelector(s); if (!e) return null; const r = e.getBoundingClientRect(); return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, vis: getComputedStyle(e).visibility !== 'hidden' && r.height > 0 } }, sel)
      const inView = (r, what, vh, vw) => { if (!r) fail(what + ': missing'); if (r.top < -0.5 || r.bottom > vh + 0.5 || r.left < -0.5 || r.right > vw + 0.5) fail(`${what}: outside the viewport (${Math.round(r.top)}..${Math.round(r.bottom)} of ${vh}, ${Math.round(r.left)}..${Math.round(r.right)} of ${vw})`) }
      // The real markup of the editor's cards (W/ui/Editor.tsx), with the real labels.
      const cards = (T) => [
        `<div class="lost-bleeps card confirm" role="alert"><p class="small" style="margin:0">${T.lost}</p><div class="row"><button class="btn ghost small-btn">${T.ok}</button></div></div>`,
        `<div class="mask-warn card confirm" role="alert"><p class="small" style="margin:0">${T.mask}</p><div class="row"><button class="btn tonal small-btn mask-warn-go">${T.go}</button></div></div>`,
        `<div class="sound-error card" role="alert" data-hard="1"><p class="small" style="margin:0">${T.sound}</p><div class="row" style="gap:8px;flex-wrap:wrap"><button class="btn tonal sound-retry">${T.retry}</button><button class="btn ghost sound-drop">${T.drop}</button></div></div>`,
      ]
      const tplCard = (T) => `<section class="card tpl-run" role="status"><div class="row"><strong class="grow">${T.tpl}</strong></div><div class="small muted tpl-step">${T.step}</div></section>`
      const setAlerts = (html) => p.evaluate((html) => {
        document.querySelectorAll('.inj-alert').forEach((e) => e.remove())
        const side = document.querySelector('.side')
        for (const h of html) { const d = document.createElement('div'); d.innerHTML = h; const e = d.firstElementChild; e.classList.add('inj-alert'); side.appendChild(e) }
      }, html)
      // The phone's large-text setting, as 130% on every size of text in the app (what it does to px text in Chrome): set again after anything is drawn, from the size the text had.
      let big = false
      const scaleText = () => p.evaluate((on) => {
        for (const e of document.querySelectorAll('#app *')) {
          if (e.dataset.fs0 === undefined) { if (!on) continue; e.dataset.fs0 = '' }
          e.style.removeProperty('font-size')
          if (!on) { delete e.dataset.fs0; continue }
          e.dataset.fs0 = getComputedStyle(e).fontSize
        }
        if (on) for (const e of document.querySelectorAll('#app *')) { if (e.dataset.fs0) e.style.setProperty('font-size', (parseFloat(e.dataset.fs0) * 1.3) + 'px', 'important') }
        // (A change of the text size from outside the page is a change of the window's layout: the squeeze looks again.)
        dispatchEvent(new Event('resize'))
      }, big)
      const openPanel = async (open) => {
        const isOpen = !!(await p.$('.panel:not([hidden])'))
        if (open && !isOpen) await p.click('.tabs button[data-g=faces]')
        if (!open && isOpen) await p.click('.panel-close')
        await p.waitForTimeout(250)
      }

      for (const [w, h, variant, withStrip, wide] of SIZES) {
        const tag = `${lang} ${w}x${h}${variant ? ' ' + variant : ''}${withStrip ? ' strip' : ''}${wide ? ' ' + wide : ''}`
        if (process.env.PINS_ONLY && !new RegExp(process.env.PINS_ONLY).test(tag)) continue
        await p.setViewportSize({ width: w, height: h })
        await p.evaluate((on) => { document.getElementById('pins-wide')?.remove(); if (on) { const st = document.createElement('style'); st.id = 'pins-wide'; st.textContent = '* { letter-spacing: 0.06em !important; }'; document.head.append(st) } }, wide === 'wide')
        // The layout is measured with the fonts in: a font that arrives later changes how many lines a text takes.
        await p.evaluate(() => document.fonts.ready)
        await p.waitForTimeout(300)
        if (variant) {
          // (The notices are the app's own nodes: taken away, or the fast one's markup turned into the reduced one's, for the one under test.)
          await p.evaluate((v) => {
            const fast = document.querySelector('.detect-fast'), red = document.querySelector('.detect-reduced')
            if (v === 'both') {
              if (!red && fast) { const c = fast.cloneNode(true); c.className = 'small detect-reduced'; c.textContent = document.documentElement.lang === 'he' ? 'הזיהוי הופחת במכשיר הזה; כדאי לבדוק את הפנים.' : 'Detection ran lighter on this device; check the faces.'; fast.before(c) }
              else if (!fast && red) { const c = red.cloneNode(true); c.className = 'small detect-fast'; c.textContent = document.documentElement.lang === 'he' ? 'זיהוי מהיר: כדאי לעבור על הפנים ולוודא שכולן מטושטשות.' : 'Fast detection: go through the faces and check that all are blurred.'; red.after(c) }
            }
            else if (v === 'fast only') red?.remove()
            else if (!red && fast) { const c = fast.cloneNode(true); c.className = 'small detect-reduced'; c.textContent = document.documentElement.lang === 'he' ? 'הזיהוי הופחת במכשיר הזה; כדאי לבדוק את הפנים.' : 'Detection ran lighter on this device; check the faces.'; fast.before(c); fast.remove() }
            else fast?.remove()
          }, variant)
          await p.waitForTimeout(300)
        }
        if (withStrip) {
          // A real state: one face's blur turned off in the Faces panel (the strip says "check", or "blocked" when it was the only one).
          await openPanel(true)
          await p.click('.panel .face >> nth=0')
          await p.waitForTimeout(300)
          const st = await p.evaluate(() => { const e = document.querySelector('.status-strip'); return e ? { state: e.dataset.state, low: e.dataset.low ?? null } : null })
          if (!st || !['check', 'blocked'].includes(st.state) || st.low) fail(`${tag}: the strip is ${JSON.stringify(st)}, wanted check or blocked, not low`)
        }
        for (const panelOpen of [true, false]) {
          await openPanel(panelOpen)
          big = wide === 'big'
          await scaleText()
          await p.waitForTimeout(150)
          const what = `${tag} ${panelOpen ? 'panel open' : 'timeline'}`

          // 1. The detection notices: under the video (never over the picture), the timeline (when it shows) below them.
          const pills = await rect('.detect-fast, .detect-reduced'), screen = await rect('.screen'), tl = await rect('.tl')
          if (!pills || !screen) fail(`${what}: no notice or no video`)
          if (pills.top < screen.bottom - 1) fail(`${what}: the notice (${Math.round(pills.top)}..${Math.round(pills.bottom)}) is over the video (${Math.round(screen.top)}..${Math.round(screen.bottom)})`)
          if (!panelOpen && tl && tl.vis && pills.bottom > tl.top + 1) fail(`${what}: the notice is over the timeline`)
          if (!panelOpen && tl && tl.vis && screen.bottom > tl.top + 1) fail(`${what}: the video overlaps the timeline`)

          // 2. The alert cards, all three at once: nothing off the screen, nothing over anything else, the page does not scroll.
          for (const [scenario, html] of [['the three alert cards', cards(T)], ['a template running and the bleeps card', [tplCard(T), cards(T)[0]]]]) {
          await setAlerts(html)
          await scaleText()
          await p.evaluate(() => document.fonts.ready)
          await p.waitForTimeout(250)
          const q = await p.evaluate(() => {
            const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, vis: getComputedStyle(e).visibility !== 'hidden' && b.height > 0 } }
            return { vh: innerHeight, vw: innerWidth, screen: r('.screen'), transport: r('.transport'), tl: r('.tl'), panel: r('.panel:not([hidden])'), tabs: r('.side > .tabs'), cards: [...document.querySelectorAll('.inj-alert')].map((e) => { const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right } }), scrollH: document.documentElement.scrollHeight, scrollW: document.documentElement.scrollWidth, squeeze: Number(document.querySelector('.editor').dataset.squeeze || 0), playerBottom: Math.max(0, ...[...document.querySelectorAll('.player > *')].filter((e) => !e.classList.contains('ctx-bar') && getComputedStyle(e).position !== 'absolute' && getComputedStyle(e).visibility !== 'hidden' && e.offsetHeight > 0).map((e) => e.getBoundingClientRect().bottom)) }
          })
          const aw = `${what} with ${scenario}`
          if (q.scrollH > q.vh + 1 || q.scrollW > q.vw + 1) fail(`${aw}: the page scrolls (${q.scrollW}x${q.scrollH} in ${q.vw}x${q.vh}, squeeze step ${q.squeeze}) ` + JSON.stringify(await p.evaluate(() => [...document.querySelectorAll('.editor > *, .player > *, .side > *')].map((e) => [e.className.toString().slice(0, 22), Math.round(e.getBoundingClientRect().top), Math.round(e.getBoundingClientRect().bottom)]))))
          if (q.tabs && q.tabs.bottom > q.vh + 0.5) fail(`${aw}: the bar of groups is off the screen ` + JSON.stringify(await p.evaluate(() => [...document.querySelectorAll('.player > *, .side > *')].map((e) => [e.className.toString().slice(0, 22), Math.round(e.getBoundingClientRect().top), Math.round(e.getBoundingClientRect().bottom), e.scrollHeight, e.clientHeight]))))
          inView(q.tabs, aw + ': the bar of groups', q.vh, q.vw)
          inView(q.screen, aw + ': the video', q.vh, q.vw)
          // The squeeze (lib/squeeze.ts) is the last resort for a large text: the cards, the bar of groups and the rest in view first, the timeline, the video and the panel give up their minimum step by step. Normal text never needs it.
          if (q.squeeze && wide !== 'big') fail(`${aw}: the layout had to squeeze (step ${q.squeeze}) at normal text`)
          const sq = q.squeeze
          if (process.env.PINS_DBG) console.log('DBG', aw, JSON.stringify(await p.evaluate(() => { const g = (s) => { const e = document.querySelector(s); if (!e) return null; const c = getComputedStyle(e); return [c.minHeight, c.height, c.flex, c.display].join(' ') }; return { ed: document.querySelector('.editor').dataset.squeeze, screen: g('.player > .screen'), player: g('.player'), side: g('.editor > .side'), tl: g('.player > .tl'), panel: g('.side > .panel') } })))
          if (q.screen.bottom - q.screen.top < (sq >= 3 ? 0 : sq === 2 ? 24 : 40)) fail(`${aw}: the video is ${Math.round(q.screen.bottom - q.screen.top)} px tall`)
          for (const [i, c] of q.cards.entries()) inView(c, `${aw}: card ${i + 1}`, q.vh, q.vw)
          const first = q.cards[0], last = q.cards[q.cards.length - 1]
          if (first.top < Math.max(q.transport.bottom, q.playerBottom) - 1) fail(`${aw}: the cards are over the transport (${Math.round(first.top)} < ${Math.round(q.transport.bottom)}) ` + JSON.stringify(await p.evaluate(() => [...document.querySelectorAll('.player > *, .side > *')].map((e) => [e.className.toString().slice(0, 22), Math.round(e.getBoundingClientRect().top), Math.round(e.getBoundingClientRect().bottom), getComputedStyle(e).minHeight]))))
          if (last.bottom > q.tabs.top + 1) fail(`${aw}: the cards are over the bar of groups`)
          if (panelOpen) {
            inView(q.panel, aw + ': the panel', q.vh, q.vw)
            if (q.panel.bottom - q.panel.top < (sq >= 3 ? 0 : sq === 2 ? 36 : sq === 1 ? 48 : q.vh <= 560 ? 36 : 76)) fail(`${aw}: the panel is ${Math.round(q.panel.bottom - q.panel.top)} px tall`)
            if (q.panel.top < last.bottom - 1 || q.panel.bottom > q.tabs.top + 1) fail(`${aw}: the panel overlaps a card or the bar of groups`)
          } else {
            inView(q.tl, aw + ': the timeline', q.vh, q.vw)
            if (q.tl.bottom - q.tl.top < (sq >= 2 ? 0 : sq === 1 ? 40 : q.vh <= 560 ? 50 : 76)) fail(`${aw}: the timeline is ${Math.round(q.tl.bottom - q.tl.top)} px tall`)
            if (q.tl.bottom > first.top + 1) fail(`${aw}: the timeline overlaps the cards ` + JSON.stringify(await p.evaluate(() => [...document.querySelectorAll('.player > *, .side > *')].map((e) => [e.className.toString().slice(0, 22), Math.round(e.getBoundingClientRect().top), Math.round(e.getBoundingClientRect().bottom)]))))
          }
          // Whole: a card's text and its buttons are not clipped (a card that scrolls inside itself hides a warning).
          const clipped = await p.evaluate(() => [...document.querySelectorAll('.inj-alert')].filter((e) => e.scrollHeight > e.clientHeight + 1 || [...e.querySelectorAll('p, button')].some((c) => { const r = c.getBoundingClientRect(), b = e.getBoundingClientRect(); return r.bottom > b.bottom + 1 || r.top < b.top - 1 || r.right > b.right + 1 || r.left < b.left - 1 })).map((e) => e.className))
          if (clipped.length) fail(`${aw}: clipped: ${clipped.join(', ')} ` + JSON.stringify(await p.evaluate(() => [...document.querySelectorAll('.side > *')].map((e) => [e.className.toString().slice(0, 14), Math.round(e.getBoundingClientRect().top), Math.round(e.getBoundingClientRect().bottom), e.scrollHeight, e.clientHeight, getComputedStyle(e).flexShrink]))) )
          if (w === 360 && panelOpen && h === 640 && scenario === 'the three alert cards') await p.screenshot({ path: `${out}/${lang}_${w}x${h}_alerts.png` })
          await setAlerts([])
          }
        }

        big = false
        await scaleText()
        if (withStrip) { await openPanel(true); await p.click('.panel .face >> nth=0'); await p.waitForTimeout(200) }
        if (variant) { console.log('ok  ', tag); continue }
        // 3. The export sheet: the warning, the gates and the button inside the viewport, in the footer and not in the scroll.
        await openPanel(true)
        await p.click(`.panel .faces-all .btn:has-text("${T.none}")`)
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
        await p.click(`.panel .faces-all .btn:has-text("${lang === 'he' ? 'הכל' : 'All'}")`)
        console.log('ok  ', tag)
      }
      await p.evaluate(() => document.getElementById('pins-wide')?.remove())
      // A phone on its side or with the keyboard up (360x420): the panel open, the mask warning and a blur's bar (.ctx-bar) under the video at once:
      // nothing off the screen, nothing over anything else, the page does not scroll.
      await p.setViewportSize({ width: 360, height: 420 })
      await openPanel(true)
      await setAlerts([cards(T)[1]])
      await p.evaluate(() => { const bar = document.createElement('div'); bar.className = 'ctx-bar inj-alert-bar'; bar.setAttribute('role', 'toolbar'); bar.innerHTML = '<button class="btn tonal small-btn">1</button><button class="btn tonal small-btn">2</button><button class="btn tonal small-btn">3</button>'; document.querySelector('.player').appendChild(bar) })
      await p.waitForTimeout(300)
      const k = await p.evaluate(() => { const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right } }; return { vh: innerHeight, vw: innerWidth, scrollH: document.documentElement.scrollHeight, screen: r('.screen'), bar: r('.ctx-bar'), card: r('.inj-alert'), panel: r('.panel:not([hidden])'), tabs: r('.side > .tabs') } })
      const kw = `${lang} 360x420 panel open with the mask card and a blur's bar`
      if (k.scrollH > k.vh + 1) fail(`${kw}: the page scrolls (${k.scrollH} in ${k.vh})`)
      for (const [name, r] of [['video', k.screen], ['bar', k.bar], ['card', k.card], ['panel', k.panel], ['bar of groups', k.tabs]]) inView(r, `${kw}: the ${name}`, k.vh, k.vw)
      if (k.screen.bottom - k.screen.top < 40) fail(`${kw}: the video is ${Math.round(k.screen.bottom - k.screen.top)} px tall`)
      if (k.panel.bottom - k.panel.top < (k.vh <= 420 ? 40 : 60)) fail(`${kw}: the panel is ${Math.round(k.panel.bottom - k.panel.top)} px tall`)
      if (k.card.top < k.screen.bottom - 1 && k.card.top < k.bar.bottom - 1) fail(`${kw}: the card is over the video or its bar`)
      if (k.panel.top < k.card.bottom - 1 || k.panel.bottom > k.tabs.top + 1) fail(`${kw}: the panel overlaps the card or the bar of groups`)
      console.log(`ok   ${lang} 360x420`)
      // A tablet (the panel beside the video): one alert card, normal text. The squeeze is for the phone's stacked layout only: the play controls stay, nothing is squeezed, the card is in view.
      for (const [w, h] of [[1024, 768], [900, 1000]]) {
        await p.setViewportSize({ width: w, height: h })
        await setAlerts([cards(T)[0]])
        await p.evaluate(() => document.fonts.ready)
        await p.waitForTimeout(800)
        const tb = await p.evaluate(() => { const r = (s) => { const e = document.querySelector(s); if (!e) return null; const b = e.getBoundingClientRect(); return { top: b.top, bottom: b.bottom, left: b.left, right: b.right, h: b.height } }; return { vh: innerHeight, vw: innerWidth, tablet: document.querySelector('.editor')?.classList.contains('tablet'), squeeze: document.querySelector('.editor').dataset.squeeze ?? null, transport: r('.transport'), card: r('.inj-alert') } })
        const tw = `${lang} ${w}x${h} tablet with one alert card`
        if (!tb.tablet) fail(`${tw}: not the tablet layout`)
        if (tb.squeeze) fail(`${tw}: the layout squeezed (step ${tb.squeeze})`)
        if (!tb.transport || tb.transport.h < 30) fail(`${tw}: the play controls are gone ${JSON.stringify(tb.transport)}`)
        inView(tb.card, tw + ': the card', tb.vh, tb.vw)
        await setAlerts([])
        console.log(`ok   ${tw}`)
      }
      await p.context().close()
    }
    // The viewport meta: an upright phone lets the keyboard shrink the layout (resizes-content), a phone on its side and a tablet (600 px both ways, held either way) does not: its layout
    // follows the viewport's height and orientation, which a keyboard would flip (see lib/keyboard.ts).
    for (const [w, h, want] of [[390, 844, 'resizes-content'], [360, 640, 'resizes-content'], [844, 390, 'resizes-visual'], [640, 360, 'resizes-visual'], [800, 1280, 'resizes-visual'], [1280, 800, 'resizes-visual'], [820, 1180, 'resizes-visual']]) {
      const q = await (await b.newContext({ locale: 'he-IL', viewport: { width: w, height: h }, screen: { width: w, height: h }, deviceScaleFactor: 1, isMobile: true, hasTouch: true })).newPage()
      await q.goto(url)
      const meta = await q.getAttribute('meta[name=viewport]', 'content')
      if (!meta.includes('interactive-widget=' + want) || (meta.match(/interactive-widget/g) ?? []).length !== 1) fail(`${w}x${h}: the viewport meta is "${meta}", wanted ${want}`)
      await q.context().close()
    }
    console.log('ok   viewport meta')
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
