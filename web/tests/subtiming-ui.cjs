// The subtitles' timing and "no gaps" in the browser (lib/cueshow.ts, ui/SubTimingControls.tsx): the step buttons, the slider and Reset move
// every subtitle in the saved SRT and in the paused preview, the readout says by how much; "no gaps" holds each subtitle until the next one,
// not over a second of silence; both are kept with the project; a bleeped word stays hidden; with a shift, times are not set by hand (a message
// with a Reset); an imported .srt sets the shift to 0. A phone (390x844), Hebrew.
// Then the layout of the panel's top (measured boxes), at 390 and 360 px, in Hebrew and English: the tabs and Done, equal gaps over and under
// them, the one row of lengths (and its unit), the switch and the timing controls.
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

/** "Splitting and timing" is a fold above the lines, closed until it is tapped: opened here. */
async function openSplit(p) {
  await p.waitForSelector('.split-set')
  if (await p.$('.split-set:not([open])')) await p.click('.split-set > summary')
  await p.waitForSelector('.split-set[open] .shift-slider')
}

/** The real boxes of the open list's top, checked; [at] names the screen in a failure. */
async function layout(p, at, short) {
  const boxes = () => p.evaluate(() => {
    const box = (e) => { const r = e.getBoundingClientRect(); return { l: r.left, r: r.right, t: r.top, b: r.bottom, w: r.width, h: r.height, cut: e.scrollWidth > e.clientWidth + 1 || e.scrollHeight > e.clientHeight + 1 } }
    const all = (s) => [...document.querySelectorAll(s)].map(box)
    const one = (s) => all(s)[0]
    const body = document.querySelector('.panel-body'), css = getComputedStyle(body), b = body.getBoundingClientRect()
    const reset = document.querySelector('.shift-reset')
    return {
      left: b.left + parseFloat(css.paddingLeft), right: b.right - parseFloat(css.paddingRight), bodyTop: b.top, contentTop: b.top + parseFloat(css.paddingTop), rtl: css.direction === 'rtl',
      head: one('.panel-head'), sheet: !!document.querySelector('.editor.tsheet'),
      tabs: one('.panel-head .subtabs'), first: one('.cue-list'), fold: one('.split-body'), done: one('.panel-done'), split: one('.split-cues'), unit: one('.split-unit'), row: one('.split-row'), chips: all('.split-row .chip'),
      noGaps: one('.no-gaps'), shift: one('.sub-shift'), slider: one('.shift-slider'), steps: all('.shift-row .btn'), ends: all('.shift-ends span'),
      reset: reset && box(reset), sideways: document.documentElement.scrollWidth > innerWidth,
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
  // A short phone's gaps are smaller, and still equal.
  const gap = short ? 6 : 8
  if (!m.sheet) fail(`${at}: not the tool sheet`)
  if (m.first.t - m.tabs.b < gap) fail(`${at}: the gap under the tabs is ${m.first.t - m.tabs.b}`)
  near(m.tabs.t - m.head.t, m.contentTop - m.tabs.b, 'the gaps over and under the tabs')
  near(m.tabs.t - m.head.t, gap, 'the gap over the tabs')
  for (const [name, x] of [['split', m.split], ['unit', m.unit], ['no gaps', m.noGaps], ['timing', m.shift]]) inside(m, x, name)
  for (const [i, x] of [m.done, m.unit, ...m.chips, ...m.steps, ...(m.reset ? [m.reset] : [])].entries()) if (x.h < 43.5 || x.w < 43.5) fail(`${at}: target ${i} is ${x.w}x${x.h}`)
  // The lengths are one row beside their unit.
  near(m.split.h, 48, 'the length of a subtitle is not one row')
  // Reset is an outlined button: its outline is what ends at the margin.
  // (Inside the fold, whose own padding is 12 px.)
  if (m.reset) near(m.rtl ? m.reset.l : m.reset.r, m.rtl ? m.fold.l + 12 : m.fold.r - 12, 'Reset does not end at the margin')
  // The ends' names are under the slider's ends.
  near(m.ends[0].l, m.slider.l, "the left end's name"); near(m.ends[1].r, m.slider.r, "the right end's name")
  if (m.ends.some((e) => e.t < m.slider.b - 1)) fail(`${at}: the ends' names are not under the slider`)
  if (m.sideways) fail(`${at}: the page scrolls sideways`)
  // Scrolled: the body still starts below the tabs.
  await p.evaluate(() => { document.querySelector('.panel-body').scrollTop = 60 })
  const s = await boxes()
  // (Scrolled, the body's first 2 px are gone: 6 px, and 4 on a short phone, whose gaps are 6.)
  if (s.bodyTop - s.tabs.b < (short ? 4 : 6)) fail(`${at}: scrolled, the gap under the tabs is ${s.bodyTop - s.tabs.b}`)
  await top()
  await lengths(p, at)
}

/** Both units of the open menu are whole on the screen and nothing covers them (without scrolling, which a click would do by itself). */
async function unitMenuSeen(p) {
  const r = await p.evaluate(() => [...document.querySelectorAll('.unit-menu [data-unit]')].map((e) => {
    const k = e.getBoundingClientRect()
    const hits = [0.1, 0.5, 0.9].flatMap((x) => [0.05, 0.5, 0.95].map((y) => document.elementFromPoint(k.left + k.width * x, k.top + k.height * y)))
    return { unit: e.dataset.unit, t: k.top, b: k.bottom, l: k.left, r: k.right, h: k.height, hidden: hits.filter((h) => !h || !e.contains(h)).length }
  }))
  if (r.length !== 2 || r.some((k) => k.hidden || k.h < 47.5 || k.t < 0 || k.l < 0 || k.b > innerH(p) || k.r > p.viewportSize().width)) fail(`the unit menu is not all in view: ${JSON.stringify(r)}`)
}
const innerH = (p) => p.viewportSize().height

const unit = async (p, chars) => {
  await p.click('.split-unit')
  await unitMenuSeen(p)
  await p.click(`.unit-menu [data-unit=${chars ? 'chars' : 'words'}]`)
  if (await p.$('.unit-menu')) fail('the unit menu stayed open')
}

/** The row of lengths: one row of equal chips, the chosen one in view when the row appears and when the unit changes, choosing moves nothing. */
async function lengths(p, at) {
  const state = () => p.evaluate(() => {
    const row = document.querySelector('.split-row'), r = row.getBoundingClientRect()
    const chips = [...row.querySelectorAll('.chip')].map((e) => { const k = e.getBoundingClientRect(); return { rule: e.dataset.split, on: e.getAttribute('aria-pressed') === 'true', name: e.getAttribute('aria-label'), x: k.left + row.scrollLeft, l: k.left, r: k.right, t: k.top, w: k.width, h: k.height, cut: e.scrollWidth > e.clientWidth + 1 || e.scrollHeight > e.clientHeight + 1 } })
    return { l: r.left, r: r.right, chips, lines: [...document.querySelectorAll('.cue-list .line-row')].map((e) => e.textContent.trim()), names: [...document.querySelectorAll('.split-cues, .split-row')].map((e) => e.getAttribute('aria-label')), unit: document.querySelector('.split-unit').getAttribute('aria-label') }
  })
  const seen = async (rule, what) => {
    await p.waitForTimeout(100)
    const s = await state(), c = s.chips.find((x) => x.rule === rule)
    if (!c) fail(`${at} ${what}: no chip ${rule}`)
    if (c.l < s.l - 1 || c.r > s.r + 1) fail(`${at} ${what}: the chosen ${rule} is out of view: ${c.l}..${c.r} in ${s.l}..${s.r}`)
  }
  const row = async (rules, what) => {
    const s = await state()
    if (s.chips.map((c) => c.rule).join() !== rules.join()) fail(`${at} ${what}: the lengths are ${s.chips.map((c) => c.rule)}`)
    if (s.chips.some((c) => !c.name)) fail(`${at} ${what}: a length with no spoken name`)
    s.chips.forEach((c) => {
      if (Math.abs(c.t - s.chips[0].t) > 1 || Math.abs(c.h - s.chips[0].h) > 1) fail(`${at} ${what}: ${c.rule} is off the row`)
      if (c.rule !== '0.0' && Math.abs(c.w - s.chips[1].w) > 1) fail(`${at} ${what}: the numbers' widths differ: ${c.w} and ${s.chips[1].w}`)
      if (c.w < 47.5 || c.h < 47.5 || c.cut) fail(`${at} ${what}: ${c.rule} is ${c.w}x${c.h}${c.cut ? ', cut' : ''}`)
    })
  }
  const choose = async (rule) => {
    const chip = p.locator(`.split-row .chip[data-split="${rule}"]`)
    await chip.evaluate((e) => e.scrollIntoView({ block: 'nearest', inline: 'nearest' }))
    await p.waitForTimeout(100)
    const before = (await state()).chips
    await chip.click()
    await p.waitForTimeout(100)
    const after = (await state()).chips
    if (!after.find((c) => c.rule === rule).on) fail(`${at}: ${rule} is not chosen`)
    after.forEach((c, i) => { if (['x', 't', 'w', 'h'].some((k) => Math.abs(c[k] - before[i][k]) > 1)) fail(`${at}: choosing ${rule} moved or resized ${c.rule}`) })
  }
  const WORDS = ['0.0', '1.0', '2.0', '3.0', '4.0', '5.0', '6.0', '8.0'], CHARS = ['0.0', '0.10', '0.15', '0.20', '0.25', '0.32', '0.42']
  await row(WORDS, 'words')
  const names = (await state())
  if (names.names.some((n) => !n) || !names.unit.startsWith(names.names[0])) fail(`${at}: the control's names: ${names.names}, ${names.unit}`)
  await choose('1.0')
  if ((await state()).lines.length !== W.length) fail(`${at}: one word to a subtitle gave ${(await state()).lines}`)
  await choose('8.0')
  if ((await state()).lines.length >= W.length) fail(`${at}: 8 words to a subtitle gave ${(await state()).lines}`)
  // The row appears again (another tool and back): the chosen last length is in view.
  await p.click('.panel-head [data-sub=style]')
  await p.click('.panel-head [data-sub=list]')
  await p.waitForSelector('.split-row')
  await seen('8.0', 'on opening')
  // The unit alone re-cuts nothing.
  const lines = (await state()).lines.join('|')
  await unit(p, true)
  if ((await state()).lines.join('|') !== lines) fail(`${at}: the unit alone re-cut the subtitles`)
  await row(CHARS, 'characters')
  await seen('0.0', 'characters, nothing of them chosen')
  const edge = await state(), rtl = await p.$eval('.split-row', (e) => getComputedStyle(e).direction === 'rtl')
  if (!edge.chips.some((c) => { const x = rtl ? edge.l : edge.r; return c.l < x - 8 && c.r > x + 8 })) fail(`${at}: no chip is cut at the row's edge: ${edge.l}..${edge.r}: ${edge.chips.map((c) => Math.round(c.l) + '-' + Math.round(c.r))}`)
  await choose('0.10')
  if ((await state()).lines.length < 2) fail(`${at}: 10 characters did not cut`)
  await choose('0.42')
  await unit(p, false)
  await unit(p, true)
  await seen('0.42', 'back to characters')
  await unit(p, false)
  await choose('0.0')
  await choose('1.0')
}

/** A short phone: the header takes no more of it than before, and an open line's masking warning stays at the top of the body, uncovered. */
async function shortPhone(p, at) {
  const head = await p.$eval('.panel-head', (e) => e.getBoundingClientRect().height)
  // (6 px over the tabs as under them: 2 px more than when the gap over them was 2.)
  if (head > 54.5) fail(`${at}: the header is ${head} px tall`)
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
      await openSplit(p)
    }
    const srt = async () => {
      await p.click('.panel-head [data-sub=make]')   // (the files are in "Create")
      const d = p.waitForEvent('download')
      await p.click('.srt-save')
      const f = await d
      const path = `${out}/subtiming-${Date.now()}.srt`
      await f.saveAs(path)
      await p.click('.panel-head [data-sub=list]')
      return parse(fs.readFileSync(path, 'utf8'))
    }
    const value = async () => (await p.textContent('.shift-value')).replace(/[\u200e\u200f\u2066-\u2069]/g, '').trim()
    await list()
    // One word per subtitle.
    await p.click('.split-row .chip[data-split="1.0"]')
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
    if (await value() !== 'בלי שינוי') fail('the readout at first: ' + await value())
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
    if (await value() !== 'בלי שינוי') fail('after reset: ' + await value())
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
    if (await value() !== 'בלי שינוי') fail('the message\'s Reset: ' + await value())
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
    if (await value() !== 'בלי שינוי') fail('the shift after an import: ' + await value())
    const back = await srt()
    if (JSON.stringify(back.map((c) => [c.start, c.end, c.text])) !== JSON.stringify(imported)) fail('the SRT after an import: ' + JSON.stringify(back))
    if (await p.evaluate(() => document.documentElement.scrollWidth > innerWidth)) fail('the panel scrolls sideways')
    // ---- the layout
    // The last two are short phones, where the header is more compact.
    for (const [locale, width, height = 844] of [['he-IL', 390], ['he-IL', 360], ['en-US', 390], ['en-US', 360], ['he-IL', 390, 664], ['he-IL', 360, 640], ['en-US', 360, 640]]) {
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
      await openSplit(q)
      // With a shift, so Reset is there.
      await q.click('.shift-later')
      await layout(q, `${locale} ${width}x${height}`, height <= 640)
      await q.screenshot({ path: `${out}/shots/layout-${locale}-${width}x${height}.png` })
      if (height <= 640) await shortPhone(q, `${locale} ${width}x${height}`)
      await c.close()
    }
    // The template editor has the same row, and it widens nothing around it.
    for (const locale of ['he-IL', 'en-US']) {
      const c = await b.newContext({ viewport: { width: 360, height: 800 }, locale, hasTouch: true, isMobile: true, colorScheme: 'dark' })
      const q = await c.newPage()
      q.on('pageerror', (e) => errors.push(e.message))
      await q.goto(url)
      await q.waitForTimeout(800)
      await q.click('.settings-btn')
      await q.click('.templates-row')
      await q.locator('.tpl-edit').first().click()
      await q.waitForSelector('.split-row')
      const w = await q.evaluate(() => {
        const row = document.querySelector('.split-row'), r = row.getBoundingClientRect(), k = document.querySelector('.split-cues').closest('.card, section, .sheet').getBoundingClientRect()
        const wider = [...document.querySelectorAll('.tpl-no-gaps, .tpl-burn, .split-cues')].filter((e) => { const x = e.getBoundingClientRect(); return x.left < -0.5 || x.right > innerWidth + 0.5 }).length
        return { l: r.left, r: r.right, box: [k.left, k.right], scrolls: row.scrollWidth > row.clientWidth, wider }
      })
      if (w.wider || w.l < w.box[0] - 1 || w.r > w.box[1] + 1 || !w.scrolls) fail(`${locale} template editor: the row of lengths widens the editor: ${JSON.stringify(w)}`)
      // The unit's menu is whole wherever its button is (at the foot of the sheet: over it), scrolling closes it, and Escape closes it alone.
      for (const block of ['start', 'end']) {
        await q.$eval('.split-unit', (e, block) => e.scrollIntoView({ block }), block)
        await q.waitForTimeout(200)
        await q.evaluate(() => document.querySelector('.split-unit').click())
        await q.waitForSelector('.unit-menu')
        await unitMenuSeen(q)
        await q.screenshot({ path: `${out}/shots/tpl-menu-${block}-${locale}.png` })
        await q.keyboard.press('Escape')
        await q.waitForTimeout(100)
        if (await q.$('.unit-menu')) fail(`${locale} template editor: Escape left the unit menu open`)
        if (!(await q.$('.split-row'))) fail(`${locale} template editor: Escape in the unit menu closed the editor`)
      }
      // (A tap right after a scroll, whose event comes only then, opens it all the same.)
      await q.$eval('.split-unit', (e) => { e.scrollIntoView({ block: 'center' }); e.click() })
      await q.waitForTimeout(200)
      await unitMenuSeen(q)
      await q.$eval('.split-unit', (e) => { let s = e; while (s && !(s.scrollHeight > s.clientHeight + 40 && getComputedStyle(s).overflowY === 'auto')) s = s.parentElement; s.scrollTop -= 40 })
      await q.waitForTimeout(200)
      if (await q.$('.unit-menu')) fail(`${locale} template editor: the unit menu stayed open over a scrolled sheet`)
      await c.close()
    }
    if (errors.length) fail('page errors: ' + errors.join('; '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
