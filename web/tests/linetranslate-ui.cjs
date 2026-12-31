// "Translate" for one subtitle and "I checked, show it", on a phone: the original and the translation typed by hand stay
// shown with no bleep; the button shows when the translation is not made from the text shown, sends that line only (the
// masked text) and is one undo step; after a bleep the translation is hidden with a note until approved, and hidden again
// by every later change; a translation that says the bleeped word can't be approved. The note and the saved .srt are
// checked at each step. The speech worker is a fake that gives fixed words, the browser's translator a stub.
// Run: node tests/linetranslate-ui.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , pageUrl, video, out] = process.argv
const url = pageUrl + (pageUrl.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2&subsmodel=base'
const fail = (m) => { throw new Error(m) }
const W = [['שלום', 1.0, 1.4], ['לכולם.', 1.5, 2.0], ['נדבר', 5.0, 5.4], ['על', 5.5, 5.7], ['סודות.', 5.8, 6.4]].map(([text, start, end]) => ({ text, start, end }))
const STUB = () => {
  window.__tr = []
  globalThis.Translator = {
    // (Not downloaded as far as the run after a bleep is concerned: it starts no download, so the translations here stay as a
    // browser with no engine for them leaves them, and are checked by hand. retranslate-ui.cjs has the automatic run.)
    availability: async () => 'downloadable',
    create: async () => ({ translate: async (s) => { window.__tr.push(s); return 'english ' + window.__tr.length }, destroy() {} }),
  }
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  let p
  try {
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'he-IL', hasTouch: true, isMobile: true, deviceScaleFactor: 2, acceptDownloads: true })
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `const W = ${JSON.stringify(W)}
self.onmessage = () => { self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W, ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, tokens: 1 } }), 300) }` }))
    await ctx.addInitScript(STUB)
    p = await ctx.newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url)
    await p.waitForTimeout(800)
    await F.pickIn(p, video, 'subs')
    await p.waitForSelector('.panel:not([hidden]) .panel-body')
    await p.click('.subs-create')
    await p.waitForSelector('.panel-head [data-sub=list]', { timeout: 30000 })
    const sub = (s) => p.click(`.panel-head [data-sub=${s}]`)
    await sub('make')
    // ---- nothing is chosen until the person chooses, the spoken language isn't offered, and the choice is remembered
    if (!(await p.$eval('.translate-go', (e) => e.disabled))) fail('"Translate" works with no language chosen')
    if (await p.$('.translate-to button[aria-checked=true]')) fail('a language is chosen for the person')
    if (await p.$('.translate-to button:has-text("עברית")')) fail('the spoken language is offered')
    await p.click('.translate-to button:has-text("אנגלית")')   // (nothing is chosen for the person: the language first)
    if (await p.$eval('.translate-go', (e) => e.disabled)) fail('"Translate" stays off with a language chosen')
    if (!(await p.evaluate(() => Object.entries(localStorage).some(([k, v]) => k.endsWith('translate.to') && v === 'en')))) fail('the choice is not remembered')
    await p.click('.translate-go')
    await p.waitForFunction(() => window.__tr.length === 2)

    let n = 0
    const srt = async () => {
      await sub('make')   // (the files are in "Create")
      const d = p.waitForEvent('download')
      await p.click('.srt-save')
      const path = `${out}/${++n}.srt`
      await (await d).saveAs(path)
      await sub('list')
      return fs.readFileSync(path, 'utf8')
    }
    const open = '.clip.open'
    const button = () => p.evaluate(() => { const e = document.querySelector('.clip.open .tr-line'); return !e ? 'none' : getComputedStyle(e).visibility === 'hidden' ? 'hidden' : e.disabled ? 'disabled' : 'shown' })
    const note = async () => ((await p.$(open + ' .cue-tr-hidden')) ? ((await p.$(open + ' .tr-approve')) ? 'ask' : 'note') : 'none')
    const value = (sel) => p.inputValue(open + ' ' + sel)
    const step = async (name, want) => {
      await p.waitForTimeout(250)
      const s = await srt()
      const got = { button: await button(), note: await note() }
      for (const k of ['button', 'note']) if (want[k] !== undefined && got[k] !== want[k]) fail(`${name}: ${k} is ${got[k]} (wanted ${want[k]})`)
      for (const has of want.has ?? []) if (!s.includes(has)) fail(`${name}: the SRT has no "${has}": ${s}`)
      for (const no of want.no ?? []) if (s.includes(no)) fail(`${name}: the SRT has "${no}": ${s}`)
      await (await p.$(open)).screenshot({ path: `${out}/${name}.png` })
    }

    await sub('list')
    await p.click('.cue-list .line-row >> nth=1')
    await p.waitForSelector(open)
    await step('1-translated', { button: 'hidden', note: 'none', has: ['נדבר על סודות.', 'english 2'] })
    // ---- no bleep: each language can be fixed alone, and both stay
    await p.fill(open + ' .line-input', 'נדבר על סודות גדולים.')
    await step('2-original-typed', { button: 'shown', note: 'none', has: ['סודות גדולים.', 'english 2'] })
    await p.fill(open + ' .cue-tr', 'my own words')
    await step('3-both-typed', { button: 'shown', note: 'none', has: ['סודות גדולים.', 'my own words'] })
    // ---- the button: this line only, one undo step
    await p.click(open + ' .tr-line')
    await p.waitForFunction(() => window.__tr.length === 3)
    if ((await p.evaluate(() => window.__tr[2])) !== 'נדבר על סודות גדולים.') fail('sent: ' + (await p.evaluate(() => window.__tr[2])))
    await step('4-translated-again', { button: 'hidden', note: 'none', has: ['english 3', 'english 1'] })
    await p.click('.edit-tools .undo-btn')
    await p.waitForTimeout(400)
    if (!(await p.$(open))) { await sub('list'); await p.click('.cue-list .line-row >> nth=1') }
    if ((await value('.cue-tr')) !== 'my own words') fail('one undo did not bring the old translation back: ' + (await value('.cue-tr')))
    // ---- a bleep: hidden with a note, shown once approved
    await p.click(open + ' .word >> nth=2') // סודות
    await p.click('.act-beep')
    await step('5-bleeped', { button: 'shown', note: 'ask', has: ['****'], no: ['סודות', 'my own words'] })
    await p.click(open + ' .tr-approve')
    await step('6-approved', { button: 'shown', note: 'none', has: ['****', 'my own words'], no: ['סודות'] })
    await p.fill(open + ' .line-input', 'נדבר על סודות ענקיים.')
    await step('7-original-edited', { note: 'ask', no: ['סודות', 'my own words'] })
    await p.click(open + ' .tr-approve')
    await step('8-approved-again', { note: 'none', has: ['my own words'] })
    await p.fill(open + ' .cue-tr', 'my own words!')
    await step('9-translation-edited', { note: 'ask', no: ['my own words'] })
    // Going back to the approved text does not bring the approval back.
    await p.fill(open + ' .cue-tr', 'my own words')
    await step('10-back-again', { note: 'ask', no: ['my own words'] })
    await p.fill(open + ' .cue-tr', 'about סודות')
    await step('11-says-the-word', { note: 'note', no: ['סודות', 'about'] })
    // ---- Translate under a bleep: the masked text only
    await p.click(open + ' .tr-line')
    await p.waitForFunction(() => window.__tr.length === 4)
    const sent = await p.evaluate(() => window.__tr[3])
    if (sent.includes('סודות') || !sent.includes('XXXX')) fail('the translator got: ' + sent)
    await step('12-translated-masked', { button: 'hidden', note: 'none', has: ['english 4', '****'], no: ['סודות'] })
    // ---- an approval is saved with the project
    await p.fill(open + ' .cue-tr', 'kept words')
    await p.click(open + ' .tr-approve')
    await step('13-approved', { note: 'none', has: ['kept words'] })
    await p.waitForTimeout(2500)
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    if ((await p.getAttribute('.tabs button[data-g=subs]', 'aria-selected')) !== 'true') await p.click('.tabs button[data-g=subs]')
    await sub('list')
    await p.click('.cue-list .line-row >> nth=1')
    await p.waitForSelector(open)
    await step('14-reopened', { note: 'none', has: ['kept words'], no: ['סודות'] })
    // ---- an approval is for the words bleeped then: one more word bleeped on another line takes it away
    // (The row that is not open: the other line.)
    const other = async () => { await p.click('.cue-list .line-row >> nth=0'); await p.waitForSelector(open); await p.waitForTimeout(300) }
    const word = async (i) => { await p.click(`${open} .word >> nth=${i}`); await p.click('.act-beep'); await p.waitForTimeout(300) }
    await other() // line 1
    await p.fill(open + ' .cue-tr', 'secrets, everyone')
    await p.click(open + ' .tr-approve')
    await step('15-other-line-approved', { note: 'none', has: ['secrets, everyone'] })
    await other() // line 2
    await word(0) // נדבר
    await other()
    await step('16-new-word-elsewhere', { note: 'ask', no: ['secrets', 'נדבר', 'סודות'] })
    await p.click(open + ' .tr-approve')
    await step('17-approved-with-both', { note: 'none', has: ['secrets, everyone'] })
    await other()
    await word(0) // that bleep removed: the approval stays
    await other()
    await step('18-bleep-removed-elsewhere', { note: 'none', has: ['secrets, everyone'], no: ['סודות'] })
    // The closed row says why too, also when the translation says the word.
    await p.fill(open + ' .cue-tr', 'about סודות')
    await other()
    const rowNote = await p.textContent('.clip.closed .cue-tr-hidden').catch(() => null)
    if (!rowNote?.includes('מופיעה בו המילה המצופצפת') || (await p.$('.clip.closed .tr-approve'))) fail('the closed row says: ' + rowNote)
    // ---- with a word chosen the hint goes; a tap into the text lets the word go, and "split here" is there at once
    await p.click(`${open} .word >> nth=0`)
    if ((await p.$(open + ' .word-hint')) || (await p.$(open + ' .cue-split'))) fail('a word is chosen, and the hint or the line\'s actions still show')
    await p.click(open + ' .cue-text')
    if (!(await p.$(open + ' .cue-split')) || (await p.$(open + ' .word.sel'))) fail('a tap into the text left the word chosen')
    // ---- with nothing picked, a video that has translations goes on in their language (shown, not remembered)
    await p.evaluate(() => { for (const k of Object.keys(localStorage)) if (k.endsWith('translate.to')) localStorage.removeItem(k) })
    await p.waitForTimeout(2500)
    await p.click('.editor .back-btn, .editor .btn.ghost >> nth=0')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.click('.tabs button[data-g=subs]')
    await sub('make')
    const chosen = await p.textContent('.translate-to button[aria-checked=true]', { timeout: 5000 }).catch(() => null)
    if (chosen !== 'אנגלית' || (await p.$eval('.translate-go', (e) => e.disabled))) fail('with translations and no pick, the choice is: ' + chosen)
    if (await p.evaluate(() => Object.keys(localStorage).some((k) => k.endsWith('translate.to')))) fail('a language nobody picked was remembered')
    // ---- nothing picked and no translation to go by (typed by hand, still empty): "Translate" on a line asks which language
    await p.click('.p-row:has-text("מחק את התרגום")')
    await p.click('.translate-manual')
    await sub('list')
    await p.click('.cue-list .line-row >> nth=1')
    await p.waitForSelector(open)
    const sentBefore = await p.evaluate(() => window.__tr.length)
    await p.click(open + ' .tr-line')
    await p.waitForSelector('.target-ask', { timeout: 5000 })
    await p.waitForTimeout(600)
    await p.screenshot({ path: `${out}/target-ask.png` })
    if ((await p.$('.target-ask button:has-text("עברית")')) || (await p.$('.target-ask button[aria-checked=true]'))) fail('the question offers the spoken language, or chooses for the person')
    await p.click('.target-ask-cancel')
    await p.click(open + ' .tr-line')
    await p.waitForTimeout(600)   // (a question answers from half a second on)
    await p.click('.target-ask button:has-text("רוסית")')
    await p.waitForTimeout(400)
    if ((await p.$('.target-ask')) || (await p.evaluate(() => window.__tr.length)) !== sentBefore || (await value('.cue-tr')) !== '') fail('choosing a language translated by itself')
    await p.click(open + ' .tr-line')
    await p.waitForFunction((n) => window.__tr.length === n + 1, sentBefore)
    console.log('linetranslate-ui ok')
  } catch (e) {
    console.log(logs.slice(-20).join('\n'))
    if (p) await p.screenshot({ path: `${out}/fail.png` }).catch(() => {})
    console.log('FAIL', e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
