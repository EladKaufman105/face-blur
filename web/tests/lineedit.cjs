// Editing the subtitles one line at a time (Edit group, "by the text"): a list of compact lines (time, text on two lines at most, marks
// for cut and bleeped words); a tap opens one line alone: its text to edit, its spoken words as chips (a tap selects a word, then Cut from the
// video / Bring back, Bleep / Remove bleep), a cut for the whole line; Back, Escape and the browser's back return to the list; the playhead
// jumps to the line. Privacy: a cut word is not in the saved SRT, a bleeped word is hidden there (****) before and after the text is edited,
// editing the text never un-bleeps and never moves a word's time. The speech model is blocked: a fake worker gives the words (as panels.cjs).
// Both phones (360x640, 390x844), Hebrew, dark; targets 44 px; no sideways scroll; the line being edited stays above a keyboard (a short viewport).
// Run: node tests/lineedit.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const url = pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2&subsmodel=base'
const fail = (m) => { throw new Error(m) }
const W = [
  ['שלום', 1.0, 1.4], ['לכולם', 1.5, 2.0], ['ברוכים', 2.1, 2.6], ['הבאים.', 2.7, 3.2],
  ['היום', 5.0, 5.4], ['נדבר', 5.5, 5.9], ['על', 6.0, 6.2], ['סודות', 6.3, 6.9], ['גדולים.', 7.0, 7.6],
  ['תודה', 9.0, 9.4], ['רבה', 9.5, 10.0],
].map(([text, start, end]) => ({ text, start, end }))

;(async () => {
  fs.mkdirSync(out + '/shots', { recursive: true })
  const b = await chromium.launch()
  try {
    for (const [vw, vh] of [[390, 844], [360, 640]]) {
      const ctx = await b.newContext({ viewport: { width: vw, height: vh }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2, colorScheme: 'dark', acceptDownloads: true })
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
      const grp = async (g) => {
        if (await p.$eval(`.tabs button[data-g=${g}]`, (e) => e.getAttribute('aria-selected') === 'true')) return
        await p.click(`.tabs button[data-g=${g}]`)
        await p.waitForSelector('.panel:not([hidden]) .panel-body')
      }
      const total = async () => Number(await p.getAttribute('.cut', 'data-total'))
      const overflow = () => p.evaluate(() => document.documentElement.scrollWidth - innerWidth)
      const tag = `${vw}x${vh}`
      // The saved SRT, as the export shows it (the Subtitles group, the list).
      const srt = async () => {
        await grp('subs')
        await p.click('.panel-head [data-sub=list]')
        const d = p.waitForEvent('download')
        await p.click('.srt-save')
        if (await p.$('.srt-ask')) fail('the SRT asked about a bleeped word that may show')
        const f = await d
        const path = `${out}/${tag}-${Date.now()}.srt`
        await f.saveAs(path)
        return fs.readFileSync(path, 'utf8')
      }
      await grp('edit')
      await p.waitForSelector('.line-row', { state: 'attached' })
      const rows = await p.$$('.line-row')
      if (rows.length !== 3) fail(tag + ': expected 3 lines, got ' + rows.length)
      // ---- the list: no chips of every line at once, compact rows, targets
      if (await p.$('.cut-cue, .line-list .word')) fail(tag + ': the words of every line are on screen at once')
      for (const r of rows) { const h = (await r.boundingBox()).height; if (h < 44) fail(tag + ': a line row is ' + h + ' px') }
      if ((await overflow()) > 0) fail(tag + ': the list scrolls sideways')
      await p.screenshot({ path: `${out}/shots/${tag}-list.png` })
      // ---- open the second line: the playhead jumps to it, the editor shows its text and its words
      await p.click('.line-row >> nth=1')
      await p.waitForSelector('.line-ed')
      await p.waitForTimeout(500)
      const at = await p.evaluate(() => document.querySelector('video').currentTime)
      if (Math.abs(at - 5.0) > 0.6) fail(tag + ': the playhead did not jump to the line: ' + at)
      if (await p.$('.line-row')) fail(tag + ': the list is still there with a line open')
      const chips = await p.$$eval('.line-ed .word', (e) => e.map((x) => x.textContent))
      if (chips.join(' ') !== 'היום נדבר על סודות גדולים.') fail(tag + ': the chips are ' + chips.join(' '))
      for (const sel of ['.line-ed .word', '.line-back', '.line-cut-all', '.line-input']) {
        for (const e of await p.$$(sel)) { const r = await e.boundingBox(); if (r.height < 44 - 0.5) fail(`${tag}: ${sel} is ${r.height} px high`) }
      }
      if ((await overflow()) > 0) fail(tag + ': the editor scrolls sideways')
      // ---- cut a word: select it, cut, the cut shows; bring it back
      if ((await total()) !== 0) fail('something is cut already')
      await p.click('.line-ed .word >> nth=3')   // סודות
      await p.waitForSelector('.word-acts')
      for (const e of await p.$$('.word-acts .btn')) { const r = await e.boundingBox(); if (r.height < 44 - 0.5) fail(tag + ': an action is ' + r.height + ' px') }
      await p.screenshot({ path: `${out}/shots/${tag}-line.png` })
      await p.click('.act-cut')
      await p.waitForTimeout(250)
      if (!((await total()) > 0.3)) fail(tag + ': the word was not cut')
      if (!(await p.$('.line-ed .word.on'))) fail(tag + ': the cut word is not marked')
      await p.click('.act-cut')
      await p.waitForTimeout(250)
      if ((await total()) !== 0 || (await p.$('.line-ed .word.on'))) fail(tag + ': the word did not come back')
      // ---- bleep a word, then edit the text: the bleep stays, the word still hidden in the SRT
      // (the word is still selected)
      await p.click('.act-beep')
      await p.waitForTimeout(300)
      if (!(await p.$('.line-ed .word.beep'))) fail(tag + ': the bleeped word is not marked')
      await p.click('.line-ed .word >> nth=1')    // נדבר: cut (stays cut for the SRT check)
      await p.click('.act-cut')
      await p.waitForTimeout(250)
      const cutOne = await total()
      await p.fill('.line-input', 'היום נדבר על סודות גדולים מאוד')
      await p.waitForTimeout(300)
      if ((await p.$$('.line-ed .word.beep')).length !== 1) fail(tag + ': a text edit changed the bleeps')
      if (await p.$('.cue-mask-warn')) fail(tag + ': a harmless edit raised the mask warning')
      if ((await total()) !== cutOne) fail(tag + ': a text edit moved a cut')
      // back to the list (Back button): the row shows the new text and its marks
      await p.click('.line-back')
      await p.waitForSelector('.line-row')
      const row = await p.$eval('.line-row >> nth=1', (e) => ({ text: e.querySelector('.line-text').textContent, cut: !!e.querySelector('.mark.cut'), beep: !!e.querySelector('.mark.beep') }))
      if (!row.text.includes('מאוד') || !row.cut || !row.beep) fail(tag + ': the row is ' + JSON.stringify(row))
      await p.screenshot({ path: `${out}/shots/${tag}-list-marks.png` })
      // privacy: the saved SRT hides the bleeped word and drops the cut one
      let s = await srt()
      if (s.includes('סודות')) fail(tag + ': the bleeped word is in the SRT');
      if (!s.includes('****')) fail(tag + ': the bleeped word is not hidden with **** in the SRT')
      if (/\bנדבר\b/.test(s)) fail(tag + ': the cut word is in the SRT')
      // and the text shown on the picture and the video's cut
      await grp('edit')
      // ---- Escape closes the line; so does the browser's back
      await p.click('.line-row >> nth=0')
      await p.waitForSelector('.line-ed')
      await p.keyboard.press('Escape')
      await p.waitForSelector('.line-row')
      await p.click('.line-row >> nth=0')
      await p.waitForSelector('.line-ed')
      await p.evaluate(() => history.back())
      await p.waitForSelector('.line-row')
      if (!(await p.$('.editor .tabs'))) fail(tag + ': back left the editor')
      // ---- the whole line: cut, marked in the list, brought back
      const before = await total()
      await p.click('.line-row >> nth=2')
      await p.waitForSelector('.line-ed')
      await p.click('.line-cut-all')
      await p.waitForTimeout(250)
      if (!((await total()) > before + 0.8)) fail(tag + ': the whole line was not cut')
      if ((await p.$$('.line-ed .word.on')).length !== 2) fail(tag + ': not every word of the line is marked cut')
      await p.click('.line-back')
      await p.waitForSelector('.line-row.gone')
      s = await srt()
      if (/תודה|רבה/.test(s)) fail(tag + ': the cut line is in the SRT')
      await grp('edit')
      await p.click('.line-row >> nth=2')
      await p.click('.line-cut-all')
      await p.waitForTimeout(250)
      if ((await total()) !== before) fail(tag + ': the line did not come back')
      await p.click('.line-back')
      // ---- remove the bleep from its word: the SRT shows the word again
      await p.click('.line-row >> nth=1')
      await p.click('.line-ed .word >> nth=3')
      await p.click('.act-beep')
      await p.waitForTimeout(300)
      if (await p.$('.line-ed .word.beep')) fail(tag + ': the bleep stays')
      await p.click('.line-back')
      s = await srt()
      if (s.includes('****') || !s.includes('סודות')) fail(tag + ': the SRT after removing the bleep: ' + s)
      // ---- a keyboard: a short viewport, the focused text is in view
      await grp('edit')
      await p.click('.line-row >> nth=0')
      await p.waitForSelector('.line-ed')
      await p.setViewportSize({ width: vw, height: Math.max(vw + 40, vh - 300) })
      await p.focus('.line-input')
      await p.waitForTimeout(900)
      const r = await p.$eval('.line-input', (e) => { const x = e.getBoundingClientRect(); return { top: x.top, bottom: x.bottom, vh: innerHeight } })
      await p.screenshot({ path: `${out}/shots/${tag}-keyboard.png` })
      console.log(JSON.stringify(r))
      if (r.top < 0 || r.bottom > r.vh) fail(tag + ': the line text is out of view with the keyboard: ' + JSON.stringify(r))
      if (errors.length) fail(tag + ': page errors: ' + errors.join(' | '))
      await ctx.close()
      console.log(tag, 'ok')
    }
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
