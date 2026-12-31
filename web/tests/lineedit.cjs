// The one page that edits subtitle words (Subtitles group, the list): compact rows (time, text on two lines at most, marks for cut and
// bleeped words); a tap opens one line alone: its text and translation to edit, its spoken words as chips (a tap chooses a word, then Cut
// from the video / Bring back, Bleep / Remove bleep), in one bar of actions that is otherwise the line's: split, merge, cut, delete. Edit -> "By text" only
// points to this page. Privacy: a cut word is not in the saved SRT, a bleeped word is hidden there (****) before and after the text is
// edited, editing the text never un-bleeps and never moves a word's time, and the mask warning of an open line sits above its text, in view
// with the keyboard up. The speech model is blocked: a fake worker gives the words (as panels.cjs).
// Both phones (360x640, 390x844), Hebrew, dark; targets 44 px; no sideways scroll.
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
      const total = async () => Number(await p.getAttribute('.cue-list', 'data-cut'))
      const overflow = () => p.evaluate(() => document.documentElement.scrollWidth - innerWidth)
      const tag = `${vw}x${vh}`
      // The saved SRT, as the export shows it (the Subtitles group, Create: the files are there).
      const srt = async () => {
        await grp('subs')
        await p.click('.panel-head [data-sub=make]')
        const d = p.waitForEvent('download')
        await p.click('.srt-save')
        if (await p.$('.srt-ask')) fail('the SRT asked about a bleeped word that may show')
        const f = await d
        const path = `${out}/${tag}-${Date.now()}.srt`
        await f.saveAs(path)
        await p.click('.panel-head [data-sub=list]')
        return fs.readFileSync(path, 'utf8')
      }
      // ---- Edit -> by text points to the one page (no second editor in the Edit group)
      await grp('edit')
      await p.waitForSelector('.cut-lines')
      if (await p.$('.line-row, .line-ed, .cue-text, .word')) fail(tag + ': the Edit group still has a line editor of its own')
      await p.screenshot({ path: `${out}/shots/${tag}-edit-pointer.png` })
      let s = await srt()   // before any edit: nothing hidden, nothing cut
      if (s.includes('****') || !s.includes('סודות') || !s.includes('נדבר')) fail(tag + ': the SRT before any edit: ' + s)
      await grp('edit')
      await p.click('.cut-lines')
      await p.waitForSelector('.cue-list .line-row')
      const rows = await p.$$('.cue-list .line-row')
      if (rows.length !== 3) fail(tag + ': expected 3 lines, got ' + rows.length)
      // ---- the list: no chips and no text boxes of every line at once, compact rows, targets
      if (await p.$('.cue-list .word, .cue-list .cue-text')) fail(tag + ': the words or text boxes of every line are on screen at once')
      for (const r of rows) { const h = (await r.boundingBox()).height; if (h < 44) fail(tag + ': a line row is ' + h + ' px') }
      if ((await overflow()) > 0) fail(tag + ': the list scrolls sideways')
      await p.screenshot({ path: `${out}/shots/${tag}-list.png` })
      // ---- open the second line: the playhead jumps to it, the editor shows its text and its words
      await p.click('.cue-list .line-row >> nth=1')
      await p.waitForSelector('.clip.open')
      await p.waitForTimeout(500)
      const at = await p.evaluate(() => document.querySelector('video').currentTime)
      if (Math.abs(at - 5.0) > 0.6) fail(tag + ': the playhead did not jump to the line: ' + at)
      if ((await p.$$('.cue-list .line-row')).length !== 2 || (await p.$$('.clip.open')).length !== 1) fail(tag + ': the other lines are not still compact rows')
      const chips = await p.$$eval('.clip.open .word', (e) => e.map((x) => x.textContent))
      if (chips.join(' ') !== 'היום נדבר על סודות גדולים.') fail(tag + ': the chips are ' + chips.join(' '))
      for (const sel of ['.clip.open .word', '.line-back', '.line-cut-all', '.cue-split', '.cue-merge', '.cue-delete', '.clip.open .time-btn', '.clip.open .line-input']) {
        for (const e of await p.$$(sel)) { const r = await e.boundingBox(); if (r.height < 44 - 0.5) fail(`${tag}: ${sel} is ${r.height} px high`) }
      }
      if ((await overflow()) > 0) fail(tag + ': the editor scrolls sideways')
      // ---- one bar of actions: the line's, and the chosen word's in their place (a second tap lets the word go); no quick bleep
      const bar = () => p.$$eval('.clip.open .line-bar > button', (e) => e.map((x) => x.className.split(' ')[0]).join(' '))
      if ((await bar()) !== 'cue-split cue-merge line-cut-all cue-delete') fail(tag + ': the line\'s bar is ' + (await bar()))
      await p.click('.clip.open .word >> nth=0')
      if ((await bar()) !== 'act-cut act-beep') fail(tag + ': a chosen word\'s bar is ' + (await bar()))
      await p.click('.clip.open .word >> nth=0')
      if ((await bar()) !== 'cue-split cue-merge line-cut-all cue-delete') fail(tag + ': the word did not let go: ' + (await bar()))
      if (await p.$('.quick-beep')) fail(tag + ': quick bleep is still there')
      // ---- opening another line closes this one
      await p.click('.cue-list .line-row >> nth=0')
      await p.waitForFunction(() => document.querySelectorAll('.clip.open').length === 1 && document.querySelector('.clip.open .time-btn').textContent.trim() === '0:00')   // (the line appears just before its first word, given at 1.0 s)
      await p.click('.cue-list .line-row >> nth=0')   // (the second line, now the first row after the open one)
      await p.waitForSelector('.clip.open')
      if ((await p.$$eval('.clip.open .word', (e) => e.map((x) => x.textContent))).join(' ') !== 'היום נדבר על סודות גדולים.') fail(tag + ': the second line did not open again')
      // ---- cut a word: select it, cut, the cut shows; bring it back
      if ((await total()) !== 0) fail('something is cut already')
      await p.click('.clip.open .word >> nth=3')   // סודות
      await p.waitForSelector('.word-acts')
      for (const e of await p.$$('.word-acts > button')) { const r = await e.boundingBox(); if (r.height < 44 - 0.5) fail(tag + ': an action is ' + r.height + ' px') }
      await p.screenshot({ path: `${out}/shots/${tag}-line.png` })
      await p.click('.act-cut')
      await p.waitForTimeout(250)
      if (!((await total()) > 0.3)) fail(tag + ': the word was not cut')
      if (!(await p.$('.clip.open .word.on'))) fail(tag + ': the cut word is not marked')
      await p.click('.act-cut')
      await p.waitForTimeout(250)
      if ((await total()) !== 0 || (await p.$('.clip.open .word.on'))) fail(tag + ': the word did not come back')
      // ---- bleep a word, then edit the text: the bleep stays, the word still hidden in the SRT
      // the picture: the subtitle on the video hides the word once it is bleeped (****), and shows it again when the bleep is taken off
      const layer = () => p.evaluate(() => { const c = document.querySelectorAll('.view canvas')[2]; const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let h = 0; for (let i = 0; i < d.length; i += 4) h = (h * 31 + d[i] + d[i + 3]) >>> 0; return h })
      await p.evaluate(() => { const v = document.querySelector('video'); v.pause(); v.currentTime = 5.3 })
      await p.waitForTimeout(700)
      const plain = await layer()
      await p.click('.act-beep')
      await p.waitForTimeout(700)
      const hidden = await layer()
      if (hidden === plain) fail(tag + ': the bleeped word still shows in the picture\'s subtitle')
      await p.click('.act-beep')
      await p.waitForTimeout(700)
      if ((await layer()) !== plain) fail(tag + ': taking the bleep off did not show the word again')
      await p.click('.act-beep')
      await p.waitForTimeout(300)
      if (!(await p.$('.clip.open .word.beep'))) fail(tag + ': the bleeped word is not marked')
      await p.click('.clip.open .word >> nth=1')    // נדבר: cut (stays cut for the SRT check)
      await p.click('.act-cut')
      await p.waitForTimeout(250)
      const cutOne = await total()
      // privacy before the text is edited: the SRT already hides the bleeped word and drops the cut one
      s = await srt()
      if (s.includes('סודות') || !s.includes('****') || /\bנדבר\b/.test(s)) fail(tag + ': the SRT before the text edit: ' + s)
      await p.waitForSelector('.clip.open')
      await p.fill('.clip.open .line-input', 'היום נדבר על סודות גדולים מאוד')
      await p.waitForTimeout(300)
      if ((await p.$$('.clip.open .word.beep')).length !== 1) fail(tag + ': a text edit changed the bleeps')
      if (await p.$('.cue-mask-warn')) fail(tag + ': a harmless edit raised the mask warning')
      if ((await total()) !== cutOne) fail(tag + ': a text edit moved a cut')
      // close: the row shows the new text and its marks (with names for a screen reader)
      await p.click('.line-back')
      await p.waitForSelector('.cue-list .line-row >> nth=2')
      const row = await p.$eval('.cue-list .line-row >> nth=1', (e) => ({ text: e.querySelector('.line-text').textContent, cut: !!e.querySelector('.mark.cut[aria-label]'), beep: !!e.querySelector('.mark.beep[aria-label]') }))
      if (!row.text.includes('מאוד') || !row.cut || !row.beep) fail(tag + ': the row is ' + JSON.stringify(row))
      await p.screenshot({ path: `${out}/shots/${tag}-list-marks.png` })
      // privacy: the saved SRT hides the bleeped word and drops the cut one
      s = await srt()
      if (s.includes('סודות')) fail(tag + ': the bleeped word is in the SRT');
      if (!s.includes('****')) fail(tag + ': the bleeped word is not hidden with **** in the SRT')
      if (/\bנדבר\b/.test(s)) fail(tag + ': the cut word is in the SRT')
      // ---- the mask warning: an edit that may show the bleeped word: the warning is above the text, in view, also with the keyboard up
      await grp('subs')
      await p.click('.panel-head [data-sub=list]')
      await p.click('.cue-list .line-row >> nth=1')
      await p.waitForSelector('.clip.open')
      await p.fill('.clip.open .line-input', 'היום על דברים גדולים מאוד ועוד')
      await p.waitForSelector('.clip.open .cue-mask-warn', { timeout: 3000 })
      const order = await p.evaluate(() => { const w = document.querySelector('.clip.open .cue-mask-warn').getBoundingClientRect(), x = document.querySelector('.clip.open .line-input').getBoundingClientRect(); return w.bottom <= x.top + 1 })
      if (!order) fail(tag + ': the warning is not above the text')
      await p.setViewportSize({ width: vw, height: Math.max(vw + 40, vh - 300) })
      await p.focus('.clip.open .line-input')
      await p.waitForTimeout(1200)
      // the warning is whole inside what scrolls (the panel's body or the page) and nothing covers it, with the list scrolled either way
      const seen = () => p.evaluate(() => {
        const w = document.querySelector('.clip.open .cue-mask-warn'), r = w.getBoundingClientRect()
        const sc = w.closest('.panel-body') || document.documentElement
        const b = sc === document.documentElement ? { top: 0, bottom: innerHeight } : sc.getBoundingClientRect()
        const hits = [0.1, 0.5, 0.9].flatMap((fx) => [0.25, 0.75].map((fy) => document.elementFromPoint(r.left + r.width * fx, r.top + r.height * fy)))
        return { top: r.top, bottom: r.bottom, bt: b.top, bb: b.bottom, covered: hits.filter((e) => !e || !w.contains(e)).length, tb: document.querySelector('.clip.open .line-input').getBoundingClientRect().bottom, vh: innerHeight }
      })
      for (const where of ['keyboard', 'scrolled down 40', 'reopened']) {
        if (where === 'reopened') { await p.evaluate(() => document.activeElement && document.activeElement.blur()); await p.setViewportSize({ width: vw, height: vh }); await p.waitForTimeout(800); await p.$eval('.line-back', (e) => { e.scrollIntoView({ block: 'nearest' }); e.click() });   // (in page: the sheet leaves a body shorter than the warning and the bar together)
           await p.waitForSelector('.clip.open', { state: 'detached', timeout: 4000 }); await p.click('.cue-list .line-row >> nth=1'); await p.waitForSelector('.clip.open .cue-mask-warn', { timeout: 3000 }) }
        else if (where !== 'keyboard') await p.evaluate((down) => { const sc = document.querySelector('.clip.open').closest('.panel-body') || document.scrollingElement; sc.scrollTop += 40 }, true)
        await p.waitForTimeout(400)
        const wr = await seen()
        if (where === 'keyboard') await p.screenshot({ path: `${out}/shots/${tag}-warn-keyboard.png` })
        console.log(where, JSON.stringify(wr))
        // (A sheet at its peek snap leaves a body under 50 px: no warning fits in it, and the sheet is dragged up to read anything. The keyboard cases above are the short ones that matter.)
        if (where === 'reopened' && wr.bb - wr.bt < 30) continue
        if (wr.top < wr.bt - 1 || wr.bottom > wr.bb + 1 || wr.bottom > wr.vh || wr.covered > 0) fail(tag + ': the warning is not whole and uncovered (' + where + '): ' + JSON.stringify(wr))
      }
      await p.focus('.clip.open .line-input')
      await p.waitForTimeout(1000)
      const w2 = await seen()
      if (w2.bb - w2.bt >= 30 && (w2.covered > 0 || w2.top < w2.bt - 1 || (w2.bb - w2.bt >= 50 && w2.tb > w2.vh)))   // (a body of 30-50 px holds the warning but no text box)
       fail(tag + ': after focusing the text: ' + JSON.stringify(w2))
      // saving the SRT asks first with a subtitle that may show a bleeped word (privacy gate stays)
      await p.setViewportSize({ width: vw, height: vh })
      await p.click('.panel-head [data-sub=make]')
      await p.click('.srt-save')
      await p.waitForSelector('.srt-ask', { timeout: 3000 })
      await p.click('.srt-ask-no')
      await p.click('.panel-head [data-sub=list]')
      await p.waitForSelector('.clip.open')
      // typed back: the bleeped word is masked by itself and the warning goes
      await p.fill('.clip.open .line-input', 'היום נדבר על סודות גדולים מאוד')
      await p.waitForFunction(() => !document.querySelector('.cue-mask-warn'), null, { timeout: 3000 })
      await p.click('.line-back')
      // ---- the whole line: cut, marked in the list, brought back
      const before = await total()
      await p.click('.cue-list .line-row >> nth=2')
      await p.waitForSelector('.clip.open')
      await p.click('.line-cut-all')
      await p.waitForTimeout(250)
      if (!((await total()) > before + 0.8)) fail(tag + ': the whole line was not cut')
      if ((await p.$$('.clip.open .word.on')).length !== 2) fail(tag + ': not every word of the line is marked cut')
      await p.click('.line-back')
      await p.waitForSelector('.line-row.gone')
      s = await srt()
      if (/תודה|רבה/.test(s)) fail(tag + ': the cut line is in the SRT')
      await p.click('.cue-list .line-row.gone')
      await p.click('.line-cut-all')
      await p.waitForTimeout(250)
      if ((await total()) !== before) fail(tag + ': the line did not come back')
      await p.click('.line-back')
      // ---- two words of one line, each chosen and bleeped, and then taken off
      await p.click('.cue-list .line-row >> nth=0')
      await p.waitForSelector('.clip.open')
      for (const k of [0, 2]) { await p.click(`.clip.open .word >> nth=${k}`); await p.click('.act-beep') }
      if ((await p.$$('.clip.open .word.beep')).length !== 2) fail(tag + ': two words are not bleeped')
      await p.screenshot({ path: `${out}/shots/${tag}-bleeped.png` })
      await p.click('.line-back')
      s = await srt()
      if (s.includes('שלום') || s.includes('ברוכים')) fail(tag + ': a bleeped word is in the SRT')
      await p.click('.cue-list .line-row >> nth=0')
      for (const k of [0, 2]) { await p.click(`.clip.open .word >> nth=${k}`); await p.click('.act-beep') }
      if (await p.$('.clip.open .word.beep')) fail(tag + ': the bleeps were not removed')
      await p.click('.line-back')
      // ---- remove the bleep from its word: the SRT shows the word again
      await p.click('.cue-list .line-row >> nth=1')
      await p.click('.clip.open .word >> nth=3')
      await p.click('.act-beep')
      await p.waitForTimeout(300)
      if (await p.$('.clip.open .word.beep')) fail(tag + ': the bleep stays')
      await p.click('.line-back')
      s = await srt()
      if (s.includes('****') || !s.includes('סודות')) fail(tag + ': the SRT after removing the bleep: ' + s)
      // ---- a line with no recognized words: cut whole, it shows struck in the list
      await grp('subs')
      await p.click('.panel-head [data-sub=list]')
      await p.evaluate(() => { const v = document.querySelector('video'); v.pause(); v.currentTime = 4.0 })
      await p.waitForTimeout(500)
      await p.click('.cue-add')
      await p.waitForFunction(() => document.querySelectorAll('.cue-list .line-row').length === 4)
      const idx = await p.$$eval('.cue-list .line-row', (r) => r.findIndex((x) => x.querySelector('.line-text').textContent === '…'))
      if (idx < 0) fail(tag + ': the new empty line is not in the list')
      await p.click(`.cue-list .line-row >> nth=${idx}`)
      await p.waitForSelector('.clip.open')
      await p.click('.line-cut-all')
      await p.waitForTimeout(250)
      await p.click('.line-back')
      await p.waitForSelector('.line-row.gone')
      // ---- the open line while typing, the warning on one line, Escape, "By text" bringing the list into view
      await grp('subs')
      await p.click('.panel-head [data-sub=list]')
      await p.waitForSelector('.cue-list .line-row')
      const rows2 = await p.$$('.cue-list .line-row')
      await rows2[2].click()
      await p.waitForSelector('.clip.open')
      await p.click('.clip.open .word >> nth=3')
      await p.click('.act-beep')
      await p.fill('.clip.open .line-input', 'היום על דברים גדולים מאוד ועוד')
      await p.waitForSelector('.clip.open .open-warn', { timeout: 3000 })
      const wh = await p.$eval('.open-warn', (e) => ({ h: e.getBoundingClientRect().height, one: getComputedStyle(e).whiteSpace === 'nowrap' }))
      if (wh.h > 30 || !wh.one) fail(tag + ': the warning is not one short line: ' + JSON.stringify(wh))
      await p.$eval('.open-warn', (e) => e.click())
      if (!(await p.$('.open-warn.full'))) fail(tag + ': a tap on the warning does not show all of it')
      await p.$eval('.open-warn', (e) => e.click())
      // typing does not move the list (the line is not scrolled to the top again as the warning comes and goes)
      const sc = () => p.evaluate(() => { const e = document.querySelector('.clip.open'); const s = e.closest('.panel-body') || document.scrollingElement; return [s.scrollTop, e.getBoundingClientRect().top] })
      await p.focus('.clip.open .line-input')
      await p.waitForTimeout(700)
      const scBefore = await sc()
      await p.keyboard.type(' אבג')
      await p.fill('.clip.open .line-input', 'היום נדבר על סודות גדולים מאוד')   // the warning goes
      await p.waitForFunction(() => !document.querySelector('.open-warn'), null, { timeout: 3000 })
      await p.fill('.clip.open .line-input', 'היום על דברים גדולים מאוד')       // and comes back
      await p.waitForSelector('.open-warn', { timeout: 3000 })
      await p.waitForTimeout(500)
      const scAfter = await sc()
      if (Math.abs(scAfter[0] - scBefore[0]) > 1) fail(tag + ': the list scrolled while typing: ' + scBefore + ' -> ' + scAfter)
      // Escape in the line closes it; Escape for a sheet over it does not
      await p.fill('.clip.open .line-input', 'היום נדבר על סודות גדולים מאוד')
      await p.waitForFunction(() => !document.querySelector('.open-warn'))
      await p.click('.export-bar .btn.primary')
      await p.waitForSelector('.export-go')
      await F.closeSheet(p)   // (the sheet's key handler is attached a moment after it shows: one Escape pressed at once can be lost)
      await p.waitForSelector('.export-go', { state: 'detached' })
      if (!(await p.$('.clip.open'))) fail(tag + ': Escape for the export sheet closed the line too')
      // Escape from a popup inside the line does not close the line
      await p.evaluate(() => { const m = document.createElement('div'); m.setAttribute('role', 'menu'); m.innerHTML = '<button id="fakepop">x</button>'; document.querySelector('.clip.open').appendChild(m) })
      await p.focus('#fakepop')
      await p.keyboard.press('Escape')
      await p.waitForTimeout(300)
      if (!(await p.$('.clip.open'))) fail(tag + ': Escape from a popup closed the line')
      await p.evaluate(() => document.querySelector('[role=menu]').remove())
      await p.focus('.clip.open .line-input')
      await p.keyboard.press('Escape')
      await p.waitForSelector('.clip.open', { state: 'detached', timeout: 3000 })
      if (!(await p.waitForFunction(() => document.activeElement && document.activeElement.classList.contains('line-row'), null, { timeout: 2000 }).then(() => true, () => false))) fail(tag + ': the focus did not go back to the line row after Escape')
      // an expanded warning is short again when the line opens next time
      await rows2[2].evaluate((e) => e.isConnected)
      await p.click('.cue-list .line-row >> nth=2')
      await p.waitForSelector('.clip.open')
      await p.fill('.clip.open .line-input', 'היום על דברים גדולים מאוד ועוד')
      await p.waitForSelector('.open-warn', { timeout: 3000 })
      await p.$eval('.open-warn', (e) => e.click())
      if (!(await p.$('.open-warn.full'))) fail(tag + ': the warning did not expand')
      await p.$eval('.line-back', (e) => e.click())
      await p.waitForSelector('.clip.open', { state: 'detached' })
      await p.click('.cue-list .line-row >> nth=2')
      await p.waitForSelector('.open-warn')
      if (await p.$('.open-warn.full')) fail(tag + ': the warning stayed expanded when the line opened again')
      await p.fill('.clip.open .line-input', 'היום נדבר על סודות גדולים מאוד')
      await p.waitForFunction(() => !document.querySelector('.open-warn'))
      await p.$eval('.line-back', (e) => e.click())
      await p.waitForSelector('.clip.open', { state: 'detached' })
      // Edit > By text opens the list and brings it into view
      await grp('edit')
      await p.click('.cut-lines')
      await p.waitForSelector('.cue-list')
      await p.waitForTimeout(800)
      const lv = await p.$eval('.cue-list', (e) => { const r = e.getBoundingClientRect(), b = (e.closest('.panel-body') || document.documentElement).getBoundingClientRect(); return { top: r.top, bt: b.top, vh: innerHeight } })
      if (lv.top < lv.bt - 2 || lv.top > lv.vh - 40) fail(tag + ': the list is not in view after "By text": ' + JSON.stringify(lv))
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
