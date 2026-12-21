// Phone feedback, round 4 (Android Chrome, Hebrew and English, 360x640 and 390x844):
//  1. home: the pictures are squares (the lead card is wide, in the grid and in the list), the newest project leads the list view too, the date, time and duration are never cut in the middle ("...:04"), the privacy rules of the pictures stay;
//  2. the context bar of a selected subtitle (and a selected blur): equal-width buttons, one 12 px line each, none cut; where they do not all fit the row says it scrolls (edge fade, the next button shows partly, scroll snap) and its last button is whole at the end;
//  3. the notice "N faces found": its own color (not the timeline's), an × and a swipe sideways dismiss it (also with reduced motion), a short swipe does not, it covers no strip, alert or picture.
// (The task stack is tested in tasks.cjs.)
// Run: node tests/phonefb4.cjs <url> <video with faces> <video with speech> <out dir>      (ONLY=home|bar|toast runs one part)
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const { swipe } = require('./touch.cjs')
const fs = require('fs')
const [, , url, faces, speech, out] = process.argv
const fail = (m) => { throw new Error(m) }
const only = process.env.ONLY
const SIZES = [[360, 640], [390, 844]]
const SRT = `1\n00:00:01,000 --> 00:00:03,000\nשלום לכולם\n\n2\n00:00:04,000 --> 00:00:06,000\nהיום נדבר\n\n3\n00:00:08,000 --> 00:00:09,000\nתודה רבה\n`

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(`${out}/a.srt`, SRT)
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const errors = []
  const page = async (w, h, lang, extra = {}) => {
    const ctx = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang === 'he' ? 'he-IL' : 'en-US', timezoneId: 'Asia/Jerusalem', colorScheme: 'dark', ...extra })
    const p = await ctx.newPage()
    p.on('pageerror', (e) => errors.push(e.message))
    await p.addInitScript((l) => { try { if (!localStorage.getItem('onit.lang')) localStorage.setItem('onit.lang', l) } catch {} }, lang)
    return p
  }
  const sideways = (p) => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)

  // ---------------------------------------------------------------- 1. home
  const seed = (p) => p.evaluate(async () => {
    const at = (days, h, m) => { const d = new Date(); d.setDate(d.getDate() - days); d.setHours(h, m, 0, 0); return d.getTime() }
    const d = await new Promise((res, rej) => { const r = indexedDB.open('onit-projects', 3); r.onupgradeneeded = () => { for (const s of ['meta', 'state', 'picture', 'video', 'fonts', 'sounds']) if (!r.result.objectStoreNames.contains(s)) r.result.createObjectStore(s) }; r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
    // Synthetic pictures only: a wide 16:9 drawing (cropped to a square by the page) with a pale face-like disc.
    const pic = (color) => { const c = document.createElement('canvas'); c.width = 320; c.height = 180; const g = c.getContext('2d'); const gr = g.createLinearGradient(0, 0, 320, 180); gr.addColorStop(0, color); gr.addColorStop(1, '#101426'); g.fillStyle = gr; g.fillRect(0, 0, 320, 180); g.fillStyle = 'rgba(255,255,255,.85)'; g.beginPath(); g.arc(110, 80, 34, 0, 7); g.fill(); g.beginPath(); g.arc(215, 95, 26, 0, 7); g.fill(); return c.toDataURL('image/jpeg', 0.8) }
    const base = { duration: 46, bytes: 297e6, detected: false, blurs: 0, cues: 0, bleeped: 0, voice: false, sounds: 0, background: false, cuts: 0, unfinished: false, thumb: null }
    const list = [
      { id: 'p1', name: 'ראיון ברחוב', updated: at(0, 9, 4), ...base, duration: 3753, detected: true, blurs: 7, thumb: pic('#2a5bd7'), thumbStamp: 1 },
      { id: 'p2', name: 'טיול בגליל עם שם ארוך מאוד מאוד שלא נכנס בשורה אחת של הכרטיס', updated: at(1, 18, 4), ...base, duration: 754, detected: true, blurs: 9, thumb: pic('#2f8f5b') },
      { id: 'p3', name: 'חתונה של נועה', updated: at(40, 9, 0), ...base, duration: 125, unfinished: true, thumb: pic('#c23b3b') },
      { id: 'p4', name: 'סיור בשוק', updated: new Date(new Date().getFullYear() - 1, 11, 17, 9, 0).getTime(), ...base, duration: 3753, cues: 5, thumb: pic('#8a5ad7') },
      { id: 'p5', name: 'ים', updated: at(60, 12, 30), ...base, cuts: 3, thumb: pic('#d7a02a') },
      { id: 'p6', name: 'הסרטון האחרון ברשימה', updated: at(70, 8, 5), ...base, cues: 5 },
    ]
    await new Promise((res, rej) => { const t = d.transaction(['meta', 'video'], 'readwrite'); for (const m of list) { t.objectStore('meta').put({ ...m, created: m.updated }, m.id); t.objectStore('video').put(new File([new Uint8Array(10)], m.name + '.mp4'), m.id) } t.oncomplete = res; t.onerror = () => rej(t.error) })
    d.close()
  })
  const showAll = async (p) => { const more = await p.$('.proj-head .small-btn'); if (more && /\(\d+\)|\d+/.test(await more.textContent())) { await more.click(); await p.waitForTimeout(150) } }
  const homeGeo = (p) => p.evaluate(() => {
    const rc = (e) => { const r = e.getBoundingClientRect(); return { w: r.width, h: r.height, top: r.top, bottom: r.bottom, left: r.left, right: r.right } }
    return [...document.querySelectorAll('.project-list > .project:not(.batch-folder)')].map((c) => {
      const th = c.querySelector('.pthumb'), when = c.querySelector('.project-when'), wr = when.getBoundingClientRect()
      const parts = [...when.querySelectorAll('.pw-date, .pw-dur')].map((e) => { const r = e.getBoundingClientRect(); return { cls: e.className, text: e.textContent.trim(), inside: r.left >= wr.left - 1 && r.right <= wr.right + 1 && r.top >= wr.top - 1 && r.bottom <= wr.bottom + 1, outside: r.top >= wr.bottom - 1 || r.left >= wr.right - 1 || r.right <= wr.left + 1, overflow: getComputedStyle(e).textOverflow } })
      const img = th.querySelector('img')
      return { id: c.id.replace('project-card-', ''), lead: c.classList.contains('lead'), card: rc(c), thumb: rc(th), parts, whenH: wr.height, pic: img ? { obscured: img.hasAttribute('data-obscured'), fit: getComputedStyle(img).objectFit, w: img.getBoundingClientRect().width, h: img.getBoundingClientRect().height } : null, ph: !!th.querySelector('.ph'), grid: getComputedStyle(c).display }
    })
  })
  if (!only || only === 'home') {
    for (const lang of ['he', 'en']) for (const [w, h] of SIZES) for (const view of ['grid', 'list']) {
      const tag = `home ${view} ${lang} ${w}x${h}`
      const p = await page(w, h, lang)
      await p.goto(url)
      await p.waitForSelector('.home-grid')
      await seed(p)
      await p.reload()
      await p.waitForSelector('.project')
      if (view === 'list') { await p.click('.view-list'); await p.waitForSelector('.project-list.as-list') }
      await showAll(p)
      await p.waitForTimeout(300)
      const g = await homeGeo(p)
      if (g.length < 6) fail(`${tag}: ${g.length} projects`)
      // The newest is the large card on top in both views; every other picture is a square.
      if (!g[0].lead || g[0].id !== 'p1') fail(`${tag}: the newest project does not lead (${g[0].id}, lead ${g[0].lead})`)
      if (g[0].card.w < w - 40) fail(`${tag}: the lead card is not wide (${g[0].card.w})`)
      if (g[0].thumb.h < 110 || g[0].thumb.w < g[0].thumb.h) fail(`${tag}: the lead picture is ${g[0].thumb.w}x${g[0].thumb.h}`)
      if (g.slice(1).some((x) => x.lead)) fail(`${tag}: more than one lead card`)
      for (const x of g.slice(1)) {
        if (Math.abs(x.thumb.w - x.thumb.h) > 1.5) fail(`${tag}: ${x.id}'s picture is ${x.thumb.w}x${x.thumb.h}, not a square`)
        if (x.pic && x.pic.fit !== 'cover') fail(`${tag}: ${x.id}'s picture is not cropped (object-fit ${x.pic.fit})`)
        if (view === 'list' && (x.thumb.w > 80 || x.card.h > 140 || x.card.w < w - 40)) fail(`${tag}: ${x.id} is not a row: ${JSON.stringify([x.thumb, x.card])}`)
        if (view === 'list' && x.card.w < w - 40) fail(`${tag}: a row is not full width`)
      }
      if (view === 'grid') {
        const sq = g.slice(1).filter((x) => x.card.top > g[0].card.bottom - 1)
        if (sq.length < 4 || new Set(sq.map((x) => Math.round(x.card.left))).size !== 2) fail(`${tag}: the rest is not a two-column grid`)
      } else {
        for (let i = 1; i < g.length; i++) if (g[i].card.top < g[i - 1].card.bottom - 1) fail(`${tag}: cards overlap`)
        if (g.slice(1).some((x) => x.grid !== 'grid')) fail(`${tag}: a row is not laid out as a row`)
      }
      // The date, the time and the duration are never cut in the middle: whole, or (the duration only) left out of a row with no room.
      for (const x of g) {
        if (x.whenH > (view === 'grid' ? 58 : 40)) fail(`${tag}: ${x.id}'s date takes ${x.whenH}px`)
        for (const q of x.parts) {
          if (q.overflow !== 'clip') fail(`${tag}: ${x.id} ${q.cls} ellipsizes (${q.overflow})`)
          if (q.cls.includes('pw-date') && !q.inside) fail(`${tag}: ${x.id}'s date "${q.text}" is cut`)
          if (!q.inside && !q.outside) fail(`${tag}: ${x.id}'s ${q.cls} "${q.text}" is half cut`)
        }
      }
      // Privacy of the pictures (as in #121 and #125): a stamped picture as it is, an unstamped one of a project with blurs coarse, an unfinished one a placeholder: never the raw frame.
      const byId = Object.fromEntries(g.map((x) => [x.id, x]))
      if (!byId.p1.pic || byId.p1.pic.obscured) fail(`${tag}: p1 (stamped) is not shown as it is`)
      if (!byId.p2.pic || !byId.p2.pic.obscured) fail(`${tag}: p2 (blurs, no stamp) is not the coarse picture`)
      if (byId.p3.pic || !byId.p3.ph) fail(`${tag}: p3 (face detection unfinished) shows a picture`)
      if (await sideways(p) > 0) fail(`${tag}: the page scrolls sideways`)
      if (lang === 'he' && w === 390) { await p.evaluate(() => scrollTo(0, 0)); await p.screenshot({ path: `${out}/home_${view}_he_390x844.png` }) }
      await p.context().close()
      console.log(`ok   ${tag}`)
    }
  }

  // ---------------------------------------------------------------- 2. the context bars
  /** The bar's buttons: equal widths, one short line each, whole labels; where they do not all fit, the row says it scrolls. */
  const checkBar = async (p, sel, tag, shot) => {
    const bar = () => p.evaluate((sel) => {
      const el = document.querySelector(sel + ' .ctx-acts')
      const er = el.getBoundingClientRect()
      const bs = [...el.querySelectorAll(':scope > .ctx-act')].map((a) => { const r = a.getBoundingClientRect(), s = a.querySelector('span'), sr = s.getBoundingClientRect(), cs = getComputedStyle(s); return { cls: a.className, text: s.textContent, name: a.getAttribute('aria-label'), w: r.width, h: r.height, left: r.left, right: r.right, font: parseFloat(cs.fontSize), lines: Math.round(sr.height / (parseFloat(cs.lineHeight) || 14)), labelL: sr.left, labelR: sr.right, whole: sr.left >= r.left - 0.5 && sr.right <= r.right + 0.5 && s.scrollWidth <= s.clientWidth + 1 } })
      const cs = getComputedStyle(el)
      return { er: { left: er.left, right: er.right, w: er.width }, scrollW: el.scrollWidth, clientW: el.clientWidth, sl: el.scrollLeft, fadeL: el.hasAttribute('data-fade-left'), fadeR: el.hasAttribute('data-fade-right'), snap: cs.scrollSnapType, mask: cs.maskImage || cs.webkitMaskImage, bs, bar: document.querySelector(sel).getBoundingClientRect().height, vw: innerWidth }
    }, sel)
    const q = await bar()
    if (q.bs.length < 4) fail(`${tag}: only ${q.bs.length} actions`)
    const ws = q.bs.filter((x) => !x.cls.includes('ctx-size')).map((x) => x.w)
    if (Math.max(...ws) - Math.min(...ws) > 0.6) fail(`${tag}: unequal widths ${ws.map((x) => x.toFixed(1))}`)
    const hs = q.bs.map((x) => x.h)
    if (Math.max(...hs) - Math.min(...hs) > 0.6) fail(`${tag}: unequal heights ${hs}`)
    for (const x of q.bs) {
      if (x.font > 13 || x.font < 10) fail(`${tag}: ${x.text} is ${x.font}px`)
      if (x.lines !== 1) fail(`${tag}: ${x.text} takes ${x.lines} lines`)
      if (!x.whole) fail(`${tag}: the label "${x.text}" is cut ${JSON.stringify(x)}`)
      if (x.h < 44) fail(`${tag}: ${x.text} is ${x.h}px high`)
      if (!x.name) fail(`${tag}: ${x.text} has no name`)
    }
    const overflow = q.scrollW > q.clientW + 1
    const inView = (x) => x.left >= q.er.left - 0.5 && x.right <= q.er.right + 0.5
    if (!overflow) {
      if (q.bs.some((x) => !inView(x))) fail(`${tag}: all fit, yet one is out of the row ${JSON.stringify(q.bs.map((x) => [x.text, x.left, x.right]))}`)
    } else {
      // The row scrolls: it says so: an edge fades, the next button shows partly (not on the edge by chance), a swipe stops at a button.
      if (!q.fadeL && !q.fadeR) fail(`${tag}: it scrolls with no edge fade`)
      if (!/^x/.test(q.snap)) fail(`${tag}: no scroll snap (${q.snap})`)
      if (!q.mask || q.mask === 'none') fail(`${tag}: the fade has no mask`)
      const partial = q.bs.filter((x) => !inView(x) && x.right > q.er.left + 8 && x.left < q.er.right - 8)
      if (partial.length < 1) fail(`${tag}: no button shows partly to hint that the row scrolls ${JSON.stringify(q.bs.map((x) => [x.text, Math.round(x.left), Math.round(x.right)]))} in ${JSON.stringify(q.er)}`)
      const full = q.bs.filter(inView).length
      if (full < 2) fail(`${tag}: only ${full} whole buttons in view`)
      if (shot) await p.screenshot({ path: `${out}/${shot}_start.png` })
      // To the end: the last button is whole, the fade is on the other edge now.
      await p.evaluate((sel) => { const el = document.querySelector(sel + ' .ctx-acts'); el.scrollLeft = el.scrollLeft < 0 || getComputedStyle(el).direction === 'rtl' ? -el.scrollWidth : el.scrollWidth }, sel)
      await p.waitForTimeout(400)
      const e = await bar()
      if (!e.fadeL && !e.fadeR) fail(`${tag}: no fade at the end`)
      if (e.fadeL === q.fadeL && e.fadeR === q.fadeR) fail(`${tag}: the fade does not follow the scroll`)
      const last = e.bs[e.bs.length - 1], first = e.bs[0]
      if (e.bs.filter((x) => x.cls.includes('ctx-act')).every((x) => !(x.left >= e.er.left - 1.5 && x.right <= e.er.right + 1.5 && /delete/.test(x.cls)))) fail(`${tag}: the Delete is not whole at the end ${JSON.stringify({ last: [last.left, last.right], er: e.er, sl: e.sl, sw: e.scrollW, cw: e.clientW })}`)
      void first
    }
    if (q.bar > 70) fail(`${tag}: the bar is ${q.bar}px high`)
    if (await sideways(p) > 0) fail(`${tag}: the page scrolls sideways`)
    return q
  }
  if (!only || only === 'bar') {
    for (const lang of ['he', 'en']) for (const [w, h] of SIZES) {
      const tag = `cue bar ${lang} ${w}x${h}`
      const p = await page(w, h, lang)
      await p.goto(url)
      await p.waitForTimeout(600)
      await F.pickIn(p, speech, 'subs')
      await p.setInputFiles('.srt-import input', `${out}/a.srt`)
      await p.waitForSelector('.cue-list .clip')
      await p.waitForTimeout(1500)
      if (await p.$('.panel:not([hidden]) .panel-close')) await p.tap('.panel:not([hidden]) .panel-close')
      await p.waitForSelector('.tl-cue')
      await p.tap('.tl-cue >> nth=1')
      await p.waitForSelector('.cue-bar', { timeout: 10000 })
      await p.waitForTimeout(500)
      const q = await checkBar(p, '.cue-bar', tag, lang === 'he' && w === 390 ? 'cuebar_he_390x844' : null)
      console.log(`ok   ${tag}: ${q.bs.length} actions, ${q.scrollW > q.clientW + 1 ? 'a scrolling row with a hint' : 'all in one row'} (${q.bs[0].w.toFixed(1)}px each)`)
      if (lang === 'he' && w === 390) {
        await p.evaluate(() => { const el = document.querySelector('.cue-bar .ctx-acts'); el.scrollLeft = 0 })
        await p.waitForTimeout(200)
        await p.screenshot({ path: `${out}/cuebar_he_390x844.png` })
      }
      // The actions still do what they did: Merge (the short label's whole name), Split and Delete.
      const names = await p.$$eval('.cue-bar .ctx-act', (e) => e.map((x) => x.getAttribute('aria-label')))
      if (!names.some((n) => /^(מזג עם|Merge with)/.test(n))) fail(`${tag}: no Merge with ... name: ${names}`)
      await p.context().close()
    }
  }

  // ---------------------------------------------------------------- 3. the notice "N faces found", and a selected blur's bar
  if (!only || only === 'toast') {
    for (const [lang, w, h, mode] of [['he', 390, 844, 'swipe'], ['en', 360, 640, 'x']]) {
      const tag = `toast ${lang} ${w}x${h} ${mode}`
      const p = await page(w, h, lang, mode === 'x' ? { reducedMotion: 'reduce' } : {})
      await p.goto(url)
      await p.waitForTimeout(600)
      await F.openEditor(p, faces)
      await F.runDetect(p, { mode: 'fast' })
      await p.waitForSelector('.rerun-toast', { timeout: 15000 }).catch(() => fail(`${tag}: no notice after the detection`))
      await p.waitForTimeout(500)
      const q = await p.evaluate(() => {
        const e = document.querySelector('.rerun-toast'), r = e.getBoundingClientRect()
        const bg = getComputedStyle(e).backgroundColor, tl = getComputedStyle(document.querySelector('.tl')).backgroundColor
        const rgb = (s) => (s.match(/[\d.]+/g) || []).slice(0, 3).map(Number)
        const A = rgb(bg), B = rgb(tl)
        const avoid = [...document.querySelectorAll('.status-strip, .alert-strip, .alert-row, .view, .first-hint, .detect-reduced, .detect-fast, .detect-selfie')].map((x) => x.getBoundingClientRect()).filter((x) => x.height > 0)
        const x = e.querySelector('.snack-x'), xr = x?.getBoundingClientRect(), u = e.querySelector('.rerun-undo').getBoundingClientRect()
        return { top: r.top, bottom: r.bottom, left: r.left, right: r.right, h: r.height, bg, tl, dist: A.reduce((s, v, i) => s + Math.abs(v - B[i]), 0), covers: avoid.some((a) => r.top < a.bottom - 0.5 && r.bottom > a.top + 0.5 && r.left < a.right && r.right > a.left), x: xr ? { w: xr.width, h: xr.height, label: x.getAttribute('aria-label') } : null, undo: { w: u.width, h: u.height, text: e.querySelector('.rerun-undo').textContent }, text: e.querySelector('.snack-text').textContent, border: getComputedStyle(e).borderInlineStartColor, vw: innerWidth, vh: innerHeight, role: e.getAttribute('role') }
      })
      console.log(tag, JSON.stringify(q))
      if (q.dist < 60) fail(`${tag}: the notice's color ${q.bg} is the timeline's ${q.tl} (distance ${q.dist})`)
      if (q.covers) fail(`${tag}: the notice covers a strip, an alert or the picture`)
      if (q.top < 0 || q.bottom > q.vh + 0.5 || q.left < -0.5 || q.right > q.vw + 0.5) fail(`${tag}: the notice is off the screen`)
      if (!q.x || q.x.w < 43.9 || q.x.h < 43.9 || !q.x.label) fail(`${tag}: no 44 px × with a name: ${JSON.stringify(q.x)}`)
      if (q.undo.h < 43.9 || !/^(בטל|Undo)$/.test(q.undo.text)) fail(`${tag}: the Undo ${JSON.stringify(q.undo)}`)
      if (q.h > 64) fail(`${tag}: the notice is ${q.h}px high`)
      if (lang === 'he') await p.screenshot({ path: `${out}/faces_toast_he_390x844.png` })
      if (mode === 'swipe') {
        // A short swipe does not dismiss it; a long one, either way, does.
        await swipe(p, '.rerun-toast .snack-text', 20, 0, { wait: 400 })
        if (!(await p.$('.rerun-toast'))) fail(`${tag}: a short swipe dismissed it`)
        const back = await p.$eval('.rerun-toast', (e) => getComputedStyle(e).transform)
        if (back !== 'none' && !/matrix\(1, 0, 0, 1, 0, 0\)/.test(back)) fail(`${tag}: a short swipe leaves it moved: ${back}`)
        await swipe(p, '.rerun-toast .snack-text', -140, 0, { wait: 600 })
        if (await p.$('.rerun-toast')) fail(`${tag}: a swipe did not dismiss it`)
        if (await p.evaluate(() => document.querySelector('.view') === null)) fail(`${tag}: the editor is gone`)
      } else {
        await p.tap('.rerun-toast .snack-x')
        await p.waitForSelector('.rerun-toast', { state: 'detached', timeout: 1000 }).catch(() => fail(`${tag}: the × did not dismiss it (reduced motion: at once)`))
      }
      // The faces are still blurred after the dismiss (the notice's × is not Undo).
      const blurs = await p.$$eval('.tl-face', (e) => e.length)
      if (!blurs) fail(`${tag}: the × or the swipe undid the detection`)
      // The selected blur's bar: the same equal buttons.
      await p.evaluate(() => { const c = document.querySelector('.panel:not([hidden]) .panel-close'); if (c) c.click() })
      await p.waitForTimeout(300)
      await p.tap('.tl-face >> nth=0')
      await p.waitForSelector('.ctx-bar:not(.cue-bar) .ctx-act', { timeout: 10000 }).catch(() => fail(`${tag}: no blur bar`))
      await p.waitForTimeout(400)
      const bq = await checkBar(p, '.player > .ctx-bar:not(.cue-bar)', `blur bar ${lang} ${w}x${h}`, lang === 'he' ? 'blurbar_he_390x844' : null)
      console.log(`ok   blur bar ${lang} ${w}x${h}: ${bq.bs.length} actions`)
      await p.context().close()
      console.log(`ok   ${tag}`)
    }
  }
  if (errors.length) fail('page errors: ' + errors.slice(0, 3).join(' | '))
  await b.close()
  console.log('PASS')
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
