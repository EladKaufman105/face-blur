// The controls the menus share (ui/controls.tsx): segments are one row and become chips when a name does not fit; a switch row
// is one switch, pressed anywhere on it; the watermark's number is how transparent it is (the stored opacity is unchanged); on a
// phone, "find faces" is in view when Faces opens.
// Run: node tests/controls.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error('FAIL ' + m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL' })
  const p = await ctx.newPage()
  p.on('pageerror', (e) => fail('page error: ' + e.message))
  try {
    // ---- segments
    await p.goto(url)
    await p.click('.settings-btn')
    const seg = '.theme-seg'
    await p.waitForSelector(seg)
    const look = () => p.evaluate((s) => {
      const el = document.querySelector(s)
      const kids = [...el.children]
      return {
        wrap: el.hasAttribute('data-wrap'),
        rows: new Set(kids.map((k) => Math.round(k.getBoundingClientRect().top))).size,
        cut: kids.some((k) => k.scrollWidth > k.clientWidth + 1),
        low: kids.some((k) => k.getBoundingClientRect().height < 40),
      }
    }, seg)
    let s = await look()
    if (s.wrap || s.rows !== 1 || s.cut) fail('short names are one row of segments: ' + JSON.stringify(s))
    const was = await p.$$eval(seg + ' button', (els) => els.map((e) => e.textContent))
    await p.$$eval(seg + ' button', (els) => els.forEach((e) => { e.firstChild.data = 'a rather long name of a choice' }))
    await p.waitForSelector(seg + '[data-wrap]')
    s = await look()
    if (s.rows < 2 || s.cut || s.low) fail('long names are chips, each whole: ' + JSON.stringify(s))
    await p.screenshot({ path: `${out}/1_wrapped.png` })
    await p.$$eval(seg + ' button', (els, names) => els.forEach((e, i) => { e.firstChild.data = names[i] }), was)
    await p.waitForSelector(seg + ':not([data-wrap])')

    // ---- a switch row
    await p.goto(url)
    await p.waitForTimeout(500)
    await F.pickIn(p, video, 'sound')
    await p.waitForSelector('.editor .enhance')
    const on = () => p.$eval('.enhance input', (e) => e.checked)
    const before = await on()
    await p.click('.enhance .grow .muted') // the line under the title, away from the switch
    if ((await on()) === before) fail('a press on the row does not switch')
    await p.click('.enhance .switch')
    if ((await on()) !== before) fail('a press on the switch does not switch')

    // ---- the watermark's transparency
    await F.openTab(p, 'picture')
    await p.click('.panel .subtabs button >> text=סימן מים')
    await p.click('.mark-seg button >> nth=0')
    const row = () => p.$eval('.mark-transparency', (e) => ({ v: Number(e.value), text: e.closest('.slider-row').querySelector('.amount-value').textContent }))
    const set = (v) => p.$eval('.mark-transparency', (e, v) => { e.value = String(v); e.dispatchEvent(new Event('input', { bubbles: true })) }, v)
    let r = await row()
    if (r.text !== '20%' || r.v !== 0.2) fail('the default, 80% opacity, reads as 20% transparent: ' + JSON.stringify(r))
    await set(0)
    r = await row()
    if (r.text !== '0%') fail('fully solid reads as 0%: ' + JSON.stringify(r))
    await set(0.8)
    r = await row()
    if (r.text !== '80%' || r.v !== 0.8) fail('as transparent as it goes reads as 80%: ' + JSON.stringify(r))
    // The stored number is still the opacity, the other way round from the one shown.
    await p.waitForFunction(() => Object.keys(localStorage).some((k) => k.endsWith('watermark') && Math.abs(JSON.parse(localStorage.getItem(k)).opacity - 0.2) < 1e-6))
      .catch(() => fail('the stored opacity is not 0.2 after 80% transparency'))
    await p.screenshot({ path: `${out}/2_watermark.png` })
    // ---- Faces before a search, on a phone's tool sheet: "find faces" is right after the words and in view; "add blur" comes after it
    const phone = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
    const q = await phone.newPage()
    q.on('pageerror', (e) => fail('page error: ' + e.message))
    await q.goto(url.replace(/&sheet=\d/, '') + '&sheet=1')
    await q.waitForTimeout(800)
    await F.openEditor(q, video)
    await F.openFaces(q)
    for (const [w, h] of [[390, 844], [360, 640]]) {
      await q.setViewportSize({ width: w, height: h })
      await q.waitForTimeout(700)
      const g = await q.evaluate(() => {
        const r = (s) => document.querySelector(s).getBoundingClientRect()
        return { words: r('.detect-card .mcard').bottom, find: r('.detect-faces'), add: r('.detect-card .add-blur').top, more: r('.detect-opts').top, panel: r('.panel-body'), vh: innerHeight }
      })
      const tag = `${w}x${h}: ` + JSON.stringify(g)
      if (g.find.top - g.words > 16) fail('"find faces" is not right after the words ' + tag)
      if (g.add < g.find.bottom || g.more < g.add) fail('"add blur" and the settings come after "find faces" ' + tag)
      if (h === 844 && g.find.bottom > Math.min(g.panel.bottom, g.vh)) fail('"find faces" is out of view on a half-open sheet ' + tag)
      await q.screenshot({ path: `${out}/3_faces_${w}.png` })
    }
    // Fast and selfie chosen and the settings folded: their warning is over "find faces", which is still in view. The add hint keeps
    // its licence-plate line only where the video has room for it.
    await q.setViewportSize({ width: 390, height: 844 })
    await q.waitForTimeout(700)
    for (const mode of ['fast', 'selfie']) {
      await q.$eval('.detect-opts', (e) => (e.open = true))
      await q.click('.mode-' + mode)
      await q.$eval('.detect-opts', (e) => (e.open = false))
      await q.$eval('.panel-body', (e) => (e.scrollTop = 0))
      await q.waitForTimeout(400)
      const g = await q.evaluate(() => {
        const r = (s) => document.querySelector(s).getBoundingClientRect()
        return { warn: r('.detect-warn'), find: r('.detect-faces'), vh: innerHeight }
      })
      if (!g.warn.height || g.warn.bottom > g.find.top || g.find.bottom > g.vh) fail(`the ${mode} warning over "find faces", both in view: ` + JSON.stringify(g))
    }
    await q.click('.add-blur')
    for (const [w, h, line] of [[390, 844, true], [360, 640, false]]) {
      await q.setViewportSize({ width: w, height: h })
      await q.waitForTimeout(700)
      const g = await q.evaluate(() => ({ line: document.querySelector('.screen-hint small').offsetHeight > 0, hint: document.querySelector('.screen-hint').offsetHeight, video: document.querySelector('.screen .view').clientHeight }))
      if (g.line !== line || g.hint > g.video * 0.3) fail(`the add hint at ${w}x${h}: ` + JSON.stringify(g))
    }
    console.log('ok: segments fall back to chips, a switch row is one switch, the watermark number is transparency, "find faces" is in view')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error(e.message); process.exit(1) })
