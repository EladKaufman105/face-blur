// The subtitles' timing and "no gaps" in the browser (lib/cueshow.ts, ui/SubTimingControls.tsx): the step buttons, the slider and Reset move
// every subtitle in the saved SRT and in the paused preview, the readout says by how much; "no gaps" holds each subtitle until the next one,
// not over a second of silence; both are kept with the project; a bleeped word stays hidden; with a shift, times are not set by hand (a message
// with a Reset); an imported .srt sets the shift to 0. A phone (390x844), Hebrew.
// Then the layout of the panel's top (measured boxes), at 390 and 360 px, in Hebrew and English: the tabs and Done, the gap under them, the
// lengths' grid, the switch and the timing controls.
// The speech model is blocked: a fake worker gives the words (as lineedit.cjs).
// Run: node tests/subtiming-ui.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const url = pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2&subsmodel=base'
const fail = (m) => { throw new Error(m) }
const W = [['אחת', 1.0, 1.4], ['שתיים', 2.1, 2.5], ['שלוש', 3.1, 3.5], ['ארבע', 6.0, 6.4], ['חמש.', 7.0, 7.4]].map(([text, start, end]) => ({ text, start, end }))
const parse = (srt) => srt.trim().split(/\n\s*\n/).map((b) => {
  const lines = b.split('\n')
  const [a, z] = lines[1].split(' --> ').map((s) => { const [h, m, sec] = s.trim().replace(',', '.').split(':'); return Math.round((+h * 3600 + +m * 60 + +sec) * 1000) })
  return { start: a, end: z, text: lines.slice(2).join(' ').replace(/[\u200e\u200f\u2066-\u2069\u202a-\u202e]/g, '') }
})
const worker = `const W = ${JSON.stringify(W)}
self.onmessage = () => { self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W, ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, tokens: 1 } }), 600) }`

/** The real boxes of the open list's top, checked; [at] names the screen in a failure. */
async function layout(p, at) {
  const boxes = () => p.evaluate(() => {
    const box = (e) => { const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, t: r.top, b: r.bottom, w: r.width, h: r.height, cut: e.scrollWidth > e.clientWidth + 1 || e.scrollHeight > e.clientHeight + 1 } }
    const all = (s) => [...document.querySelectorAll(s)].map(box)
    const one = (s) => all(s)[0]
    const body = document.querySelector('.panel-body'), css = getComputedStyle(body), b = body.getBoundingClientRect()
    const reset = document.querySelector('.shift-reset')
    let words = null
    if (reset) { const range = document.createRange(); range.selectNodeContents(reset); words = range.getBoundingClientRect() }
    return {
      left: b.left + parseFloat(css.paddingLeft), right: b.right - parseFloat(css.paddingRight), bodyTop: b.top, rtl: css.direction === 'rtl',
      tabs: one('.panel-head .subtabs'), done: one('.panel-done'), split: one('.split-cues .row'), seg: all('.split-by button'), chips: all('.split-cues .chip'),
      noGaps: one('.no-gaps'), shift: one('.sub-shift'), slider: one('.shift-slider'), steps: all('.shift-row .btn'), ends: all('.shift-ends span'),
      reset: reset && box(reset), words: words && { l: words.left, r: words.right }, sideways: document.documentElement.scrollWidth > innerWidth,
    }
  })
  const near = (a, b, what) => { if (Math.abs(a - b) > 1) fail(`${at}: ${what}: ${a} and ${b}`) }
  const inside = (m, x, what) => { if (x.l < m.left - 1 || x.r > m.right + 1) fail(`${at}: ${what} outside the margins: ${x.l}..${x.r}, content ${m.left}..${m.right}`) }
  const top = () => p.evaluate(() => { document.querySelector('.panel-body').scrollTop = 0 })
  await top()
  let m = await boxes()
  near(m.tabs.h, m.done.h, 'the tabs and Done are not as tall as each other')
  near(m.tabs.t, m.done.t, 'the tabs and Done are not on one line')
  near(Math.min(m.tabs.l, m.done.l), m.left, "the header's left edge")
  near(Math.max(m.tabs.r, m.done.r), m.right, "the header's right edge")
  if (m.split.t - m.tabs.b < 8) fail(`${at}: the gap under the tabs is ${m.split.t - m.tabs.b}`)
  for (const [name, x] of [['split', m.split], ['no gaps', m.noGaps], ['timing', m.shift]]) inside(m, x, name)
  for (const [i, x] of [m.done, ...m.seg, ...m.chips, ...m.steps, ...(m.reset ? [m.reset] : [])].entries()) if (x.h < 43.5 || x.w < 43.5) fail(`${at}: target ${i} is ${x.w}x${x.h}`)
  if (m.reset) near(m.rtl ? m.words.l : m.words.r, m.rtl ? m.left : m.right, "Reset's words do not end at the margin")
  // The ends' names are under the slider's ends.
  near(m.ends[0].l, m.slider.l, "the left end's name"); near(m.ends[1].r, m.slider.r, "the right end's name")
  if (m.ends.some((e) => e.t < m.slider.b - 1)) fail(`${at}: the ends' names are not under the slider`)
  if (m.sideways) fail(`${at}: the page scrolls sideways`)
  // Scrolled: the body still starts below the tabs.
  await p.evaluate(() => { document.querySelector('.panel-body').scrollTop = 60 })
  const s = await boxes()
  if (s.bodyTop - s.tabs.b < 6) fail(`${at}: scrolled, the gap under the tabs is ${s.bodyTop - s.tabs.b}`)
  await top()
  // The lengths: 4 equal cells in a row, nothing cut, and choosing one moves and resizes nothing.
  for (const [mode, n] of [[0, 8], [1, 7]]) {
    await p.click(`.split-by button >> nth=${mode}`)
    let was = null
    for (const pick of [0, n - 1, 1]) {
      await p.click(`.split-cues .chip >> nth=${pick}`)
      await top()
      const c = (await boxes()).chips
      if (c.length !== n) fail(`${at}: ${c.length} lengths, not ${n}`)
      c.forEach((x, i) => {
        near(x.w, c[0].w, `length ${i}'s width`); near(x.h, c[0].h, `length ${i}'s height`); near(x.t, c[i - (i % 4)].t, `length ${i}'s row`)
        inside(m, x, `length ${i}`)
        if (x.cut) fail(`${at}: length ${i}'s name is cut`)
      })
      if (c[4].t < c[0].b + 4) fail(`${at}: the second row touches the first`)
      const now = JSON.stringify(c.map((x) => [x.l, x.t, x.w, x.h].map(Math.round)))
      if (was && now !== was) fail(`${at}: choosing a length changed the cells: ${was} then ${now}`)
      was = now
    }
  }
  await p.click('.split-by button >> nth=0')
}

/** A short phone: the header takes no more of it than before, and an open line's masking warning stays at the top of the body, uncovered. */
async function shortPhone(p, at) {
  const head = await p.$eval('.panel-head', (e) => e.getBoundingClientRect().height)
  if (head > 52.5) fail(`${at}: the header is ${head} px tall`)
  await p.click('.cue-list .line-row >> nth=0')
  await p.waitForSelector('.clip.open')
  await p.click('.clip.open .word >> nth=0')
  await p.click('.word-acts .act-beep')
  // Another text over the bleeped word: it may show.
  await p.fill('.clip.open .line-input', 'משהו אחר לגמרי כאן ועוד')
  await p.waitForSelector('.clip.open .cue-mask-warn', { timeout: 3000 })
  await p.evaluate(() => document.activeElement && document.activeElement.blur())
  // Scrolled until the warning's own place is above the body: it sticks.
  await p.evaluate(() => { const body = document.querySelector('.panel-body'), w = document.querySelector('.clip.open .cue-mask-warn'); body.scrollTop += w.getBoundingClientRect().top - body.getBoundingClientRect().top + 40 })
  await p.waitForTimeout(300)
  const w = await p.evaluate(() => {
    const e = document.querySelector('.clip.open .cue-mask-warn'), r = e.getBoundingClientRect(), b = document.querySelector('.panel-body').getBoundingClientRect()
    const hits = [0.1, 0.5, 0.9].flatMap((x) => [0.25, 0.75].map((y) => document.elementFromPoint(r.left + r.width * x, r.top + r.height * y)))
    return { top: r.top, bottom: r.bottom, bodyTop: b.top, bodyBottom: b.bottom, covered: hits.filter((h) => !h || !e.contains(h)).length }
  })
  if (Math.abs(w.top - w.bodyTop) > 1 || w.bottom > w.bodyBottom + 1 || w.covered) fail(`${at}: the masking warning is not at the top and uncovered: ${JSON.stringify(w)}`)
  await p.screenshot({ path: `${out}/shots/warn-${at.replace(' ', '-')}.png` })
}

;(async () => {
  fs.mkdirSync(out + '/shots', { recursive: true })
  const b = await chromium.launch()
  try {
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2, colorScheme: 'dark', acceptDownloads: true })
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: worker }))
    const p = await ctx.newPage()
    const errors = []
    p.on('pageerror', (e) => errors.push(e.message))
    await p.goto(url)
    await p.waitForTimeout(800)
    await F.pickIn(p, video, 'subs')
    await p.waitForSelector('.panel:not([hidden]) .panel-body')
    await p.click('.subs-create')
    await p.waitForSelector('.panel-head [data-sub=list]', { timeout: 30000 })
    const list = async () => {
      await F.openTab(p, 'subs')
      await p.click('.panel-head [data-sub=list]')
      await p.waitForSelector('.sub-timing .shift-slider')
    }
    const srt = async () => {
      const d = p.waitForEvent('download')
      await p.click('.srt-save')
      const f = await d
      const path = `${out}/subtiming-${Date.now()}.srt`
      await f.saveAs(path)
      return parse(fs.readFileSync(path, 'utf8'))
    }
    const value = async () => (await p.textContent('.shift-value')).replace(/[\u200e\u200f\u2066-\u2069]/g, '').trim()
    await list()
    // One word per subtitle.
    await p.click('.split-by button >> nth=0')
    await p.click('.split-cues .chip >> text=/^1$/')
    const base = await srt()
    if (base.length !== W.length) fail('expected a subtitle per word: ' + JSON.stringify(base))
    // The preview's subtitle layer at [at] seconds: how much is drawn there, and what.
    const layer = async (at) => {
      await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, at)
      await p.waitForTimeout(700)
      return drawn()
    }
    const drawn = () => p.evaluate(() => { const c = document.querySelectorAll('.view canvas')[2]; const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let n = 0; for (let i = 3; i < d.length; i += 4) if (d[i] > 200) n++; return n })

    // ---- the shift: buttons, slider, reset
    if (await value() !== 'ללא שינוי') fail('the readout at first: ' + await value())
    if (await p.$('.shift-reset')) fail('a reset with nothing to reset')
    const moved = (list_, by) => list_.every((c, i) => Math.abs(c.start - base[i].start - by) <= 1 && Math.abs(c.end - base[i].end - by) <= 1)
    await p.click('.shift-later'); await p.click('.shift-later')
    if (await value() !== '0.10 שנ׳ מאוחר יותר') fail('two steps later: ' + await value())
    let s = await srt()
    if (!moved(s, 100)) fail('0.1 s later in the SRT: ' + JSON.stringify([base, s]))
    // A paused frame just before the first subtitle's stored start: empty now, and drawn once it is moved earlier (without a seek).
    await p.click('.shift-reset')
    const before = await layer(base[0].start / 1000 - 0.15)
    await p.locator('.shift-slider').fill('-0.3')
    await p.waitForTimeout(500)
    if (await value() !== '0.30 שנ׳ מוקדם יותר') fail('the slider: ' + await value())
    const after = await drawn()
    if (!(after > before + 50)) fail(`the paused preview did not follow the slider: ${before} then ${after} pixels`)
    s = await srt()
    if (!moved(s, -300)) fail('0.3 s earlier in the SRT: ' + JSON.stringify([base, s]))
    await p.click('.shift-reset')
    if (await value() !== 'ללא שינוי') fail('after reset: ' + await value())
    if (!moved(await srt(), 0)) fail('reset did not bring the times back')

    // ---- no gaps
    await p.click('.no-gaps')
    s = await srt()
    let held = -1
    for (let i = 0; i < base.length; i++) {
      const gap = i + 1 < base.length ? base[i + 1].start - base[i].end : Infinity
      const want = gap < 1000 ? base[i + 1].start : base[i].end
      if (Math.abs(s[i].end - want) > 1 || Math.abs(s[i].start - base[i].start) > 1) fail(`no gaps, subtitle ${i} (gap ${gap}): ${JSON.stringify([base[i], s[i]])}`)
      if (gap > 100 && gap < 1000) held = i
    }
    if (held < 0) fail('no short gap to test: ' + JSON.stringify(base))
    const inGap = (base[held].end + base[held + 1].start) / 2000
    const on = await layer(inGap)
    await p.click('.no-gaps')
    await p.waitForTimeout(500)
    const off = await drawn()
    if (!(on > off + 50)) fail(`no gaps in the paused preview: ${on} pixels on, ${off} off`)
    await p.click('.no-gaps')

    // ---- a bleeped word stays hidden, shifted and held
    await p.click('.cue-list .line-row >> nth=1')
    await p.click('.clip.open .word >> nth=0')
    await p.click('.word-acts .act-beep')
    await p.click('.line-back')
    await p.locator('.shift-slider').fill('0.5')
    s = await srt()
    if (s.filter((c) => c.text.includes('****')).length !== 1 || s.some((c) => c.text.includes('שתיים'))) fail('the bleeped word in the shifted SRT: ' + JSON.stringify(s))

    // ---- kept with the project
    await p.screenshot({ path: `${out}/shots/subtiming.png` })
    await p.waitForTimeout(2500)
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await list()
    if (await value() !== '0.50 שנ׳ מאוחר יותר') fail('the shift after reopening: ' + await value())
    if (!(await p.isChecked('.no-gaps input'))) fail('"no gaps" after reopening')
    const again = await srt()
    if (JSON.stringify(again) !== JSON.stringify(s)) fail('the SRT after reopening: ' + JSON.stringify([s, again]))

    // ---- times are set by hand only with no shift: add here, start here, end here and a dragged edge change nothing (the saved project, the
    // undo stack of the project just opened) and say why, with a Reset; after it they work. With "no gaps" alone nothing is blocked.
    const saved = () => p.evaluate(async () => {
      const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /projects/.test(n))
      const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
      const rows = await new Promise((res, rej) => { const r = db.transaction('state').objectStore('state').getAll(); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
      db.close()
      return JSON.stringify(rows.map((x) => x.cues.map((c) => [c.id, c.start, c.end, c.text, c.wi])))
    })
    const undoOff = () => p.$eval('.undo-btn', (e) => e.disabled)
    const seek = async (t) => { await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, t); await p.waitForTimeout(500) }
    const closePanel = async () => { if (await p.$('.panel:not([hidden])')) await p.click('.panel-close') }
    const cueTimes = () => p.evaluate(() => [...document.querySelectorAll('.tl-cue')].map((e) => [+e.dataset.a, +e.dataset.b]))
    const fourth = '.tl-cue:has-text("ארבע")'
    const select = async () => { await closePanel(); if (!(await p.$(fourth + '.on'))) await p.click(fourth); await p.waitForSelector('.cue-bar') }
    const drag = async () => {
      await p.locator('.tl-cue.on').scrollIntoViewIfNeeded()
      const h = await p.locator('.tl-cue.on .tl-handle.end').boundingBox()
      await p.mouse.move(h.x + h.width / 2, h.y + h.height / 2)
      await p.mouse.down()
      await p.mouse.move(h.x + h.width / 2 + 20, h.y + h.height / 2, { steps: 4 })
      await p.mouse.move(h.x + h.width / 2 + 40, h.y + h.height / 2, { steps: 4 })
      await p.mouse.up()
      await p.waitForTimeout(300)
    }
    // Where each is tried: a free place for a new line (5 s), and inside and after the fourth line (6.0 to 6.4 s).
    const acts = {
      'add here': async () => { await list(); await seek(5); await p.click('.cue-add') },
      'start here': async () => { await select(); await seek(6.1); await p.click('.cue-start') },
      'end here': async () => { await select(); await seek(6.7); await p.click('.cue-end') },
      'a dragged edge': async () => { await select(); await drag() },
    }
    const refused = async (name) => {
      const before = await saved(), times = await (async () => { await closePanel(); return JSON.stringify(await cueTimes()) })()
      await acts[name]()
      const toast = await p.waitForSelector('.timing-toast', { timeout: 5000 }).catch(() => fail(name + ': no message'))
      const text = await toast.textContent()
      if (!text.includes('כדי לקבוע זמנים ידנית צריך לאפס את תזמון הכתוביות') || !text.includes('איפוס')) fail(name + ': the message ' + text)
      await p.screenshot({ path: `${out}/shots/subtiming-refused.png` })
      if (await p.$eval('.timing-toast .snack-text', (e) => e.scrollWidth > e.clientWidth + 1 || e.scrollHeight > e.clientHeight + 1)) fail(name + ': the message is cut short')
      await p.waitForTimeout(2500)
      if (await saved() !== before) fail(`${name} changed the subtitles: ${before} then ${await saved()}`)
      if (!(await undoOff())) fail(name + ' left an undo step')
      await closePanel()
      if (JSON.stringify(await cueTimes()) !== times) fail(name + ' moved a subtitle on the timeline')
    }
    if (!(await undoOff())) fail('an undo step in a project just opened')
    for (const name of Object.keys(acts)) {
      await refused(name)
      await p.click('.timing-toast .snack-x')
      await p.waitForSelector('.timing-toast', { state: 'detached' })
    }
    await refused('add here')
    await p.click('.timing-reset')
    await p.waitForSelector('.timing-toast', { state: 'detached' })
    await list()
    if (await value() !== 'ללא שינוי') fail('the message\'s Reset: ' + await value())
    if (!(await undoOff())) fail('the Reset made the edit by itself')
    for (const name of Object.keys(acts)) {
      const before = await saved()
      await acts[name]()
      await p.waitForTimeout(2500)
      if (await p.$('.timing-toast')) fail(name + ': refused with no shift')
      if (await saved() === before) fail(name + ': nothing changed with no shift')
      if (await undoOff()) fail(name + ': no undo step')
    }

    // ---- an imported .srt is taken as written, and the shift goes back to 0
    await list()
    await p.locator('.shift-slider').fill('-0.5')
    await p.click('.no-gaps')
    const imported = [[100, 900, 'ראשונה'], [3000, 3600, 'שנייה']]
    const stamp = (x) => `00:00:0${Math.floor(x / 1000)},${String(x % 1000).padStart(3, '0')}`
    fs.writeFileSync(`${out}/in.srt`, imported.map(([a, z, text], i) => `${i + 1}\n${stamp(a)} --> ${stamp(z)}\n${text}\n`).join('\n'))
    await p.click('.panel-head [data-sub=make]')
    await p.setInputFiles('.srt-import input', `${out}/in.srt`)
    await p.click('.srt-confirm-yes')
    await p.waitForTimeout(1500)
    await list()
    if (await value() !== 'ללא שינוי') fail('the shift after an import: ' + await value())
    const back = await srt()
    if (JSON.stringify(back.map((c) => [c.start, c.end, c.text])) !== JSON.stringify(imported)) fail('the SRT after an import: ' + JSON.stringify(back))
    if (await p.evaluate(() => document.documentElement.scrollWidth > innerWidth)) fail('the panel scrolls sideways')
    // ---- the layout
    // The last two are short phones, where the header is more compact.
    for (const [locale, width, height = 844] of [['he-IL', 390], ['he-IL', 360], ['en-US', 390], ['en-US', 360], ['he-IL', 360, 640], ['en-US', 360, 640]]) {
      const c = await b.newContext({ viewport: { width, height }, locale, hasTouch: true, isMobile: true, colorScheme: 'dark' })
      await c.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
      await c.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: worker }))
      const q = await c.newPage()
      q.on('pageerror', (e) => errors.push(e.message))
      await q.goto(url)
      await q.waitForTimeout(800)
      await F.pickIn(q, video, 'subs')
      await q.click('.subs-create')
      await q.waitForSelector('.panel-head [data-sub=list]', { timeout: 30000 })
      await F.openTab(q, 'subs')
      await q.click('.panel-head [data-sub=list]')
      await q.waitForSelector('.sub-timing .shift-slider')
      // With a shift, so Reset is there.
      await q.click('.shift-later')
      await layout(q, `${locale} ${width}x${height}`)
      await q.screenshot({ path: `${out}/shots/layout-${locale}-${width}x${height}.png` })
      if (height <= 640) await shortPhone(q, `${locale} ${width}x${height}`)
      await c.close()
    }
    if (errors.length) fail('page errors: ' + errors.join('; '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
