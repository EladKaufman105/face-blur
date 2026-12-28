// The subtitles' timing and "no gaps" in the browser (lib/cueshow.ts, ui/SubTimingControls.tsx): the step buttons, the slider and Reset move
// every subtitle in the saved SRT and in the paused preview, the readout says by how much; "no gaps" holds each subtitle until the next one,
// not over a second of silence; both are kept with the project; a bleeped word stays hidden. A phone (390x844), Hebrew.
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

;(async () => {
  fs.mkdirSync(out + '/shots', { recursive: true })
  const b = await chromium.launch()
  try {
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2, colorScheme: 'dark', acceptDownloads: true })
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `const W = ${JSON.stringify(W)}
self.onmessage = () => { self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W, ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, tokens: 1 } }), 600) }` }))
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

    // ---- a line typed by hand while the subtitles are shifted, over the bleeped word as it is on screen
    await p.click('.cue-list .line-row >> nth=1')
    await p.click('.clip.open .cue-delete')
    await p.locator('.shift-slider').fill('-0.5')
    await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, W[1].start)
    await p.waitForTimeout(700)
    await p.click('.cue-add')
    await p.waitForTimeout(400)
    if (!(await p.$('.clip.open textarea.line-input'))) await p.click('.cue-list .line-row >> nth=1')
    await p.waitForSelector('.clip.open textarea.line-input')
    await p.fill('.clip.open textarea.line-input', 'טוו')
    await p.click('.line-back')
    // The line was typed for what was on screen then: it is warned about (its word may be the bleeped one respelled), at this and any later shift.
    for (const shift of ['-0.5', '0', '0.5']) {
      await p.locator('.shift-slider').fill(shift)
      await p.waitForTimeout(400)
      if (!(await p.$('.mask-warn'))) fail(`no warning for the typed line at ${shift}`)
    }
    await p.screenshot({ path: `${out}/shots/subtiming-typed.png` })
    // (The rest of the run reads the SRT without the question the warning asks.)
    await p.click('.cue-list .line-row >> nth=1')
    await p.click('.clip.open .cue-delete')
    await p.locator('.shift-slider').fill('0.5')
    await p.waitForTimeout(400)
    s = await srt()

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
    if (await p.evaluate(() => document.documentElement.scrollWidth > innerWidth)) fail('the panel scrolls sideways')
    if (errors.length) fail('page errors: ' + errors.join('; '))
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
