// The translations when the bleeps change, on a phone: the bleeped line is translated again by itself from the masked text (quick
// taps: once), says so meanwhile, and the saved .srt waits for it; a translation typed by hand waits for the person's approval; one undo takes it all back; a project reopened while it waits goes on. The speech worker and the translator are fakes.
// Run: node tests/retranslate-ui.cjs <url> <video> <out dir>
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
    availability: async () => 'available',
    create: async () => ({ translate: async (s) => {
      window.__tr.push(s)
      const n = window.__tr.length
      await new Promise((r) => setTimeout(r, +localStorage.slow > 1 ? +localStorage.slow : localStorage.slow ? 8000 : 600))
      return 'english ' + n + (s.includes('XXXX') ? ' XXXX' : '')
    }, destroy() {} }),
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
    // ---- the empty fields asked for ("add by hand") during the first translation are still filled by it
    await p.evaluate(() => { localStorage.slow = '3000' })
    await p.click('.translate-to button:has-text("אנגלית")')   // (nothing is chosen for the person: the language first)
    await p.click('.translate-go')
    await p.click('.translate-manual')
    await p.waitForFunction(() => window.__tr.length === 2)
    // (The answers come a moment later.)
    await p.waitForSelector('.translate-go', { timeout: 15000 })
    await p.evaluate(() => { delete localStorage.slow })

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
    const note = () => p.evaluate(() => document.querySelector('.clip.open .cue-tr-hidden')?.textContent ?? '')
    const value = () => p.inputValue(open + ' .cue-tr')
    const line = async (i) => {
      if (await p.$('.clip.open .line-back')) await p.click('.clip.open .line-back')
      await p.click(`.cue-list .line-row >> nth=${i}`)
      await p.waitForSelector(open)
    }
    const word = async (i) => { await p.click(`${open} .word >> nth=${i}`); await p.click('.act-beep') }
    const settled = () => p.waitForFunction(() => !document.querySelector('.clip.open .cue-tr-hidden')?.textContent.includes('מתרגם'), null, { timeout: 30000 })
    const has = (s, yes, no, name) => {
      for (const t of yes) if (!s.includes(t)) fail(`${name}: the SRT has no "${t}": ${s}`)
      for (const t of no) if (s.includes(t)) fail(`${name}: the SRT has "${t}": ${s}`)
    }

    await sub('list')
    await line(0)
    if ((await value()) !== 'english 1') fail('the first translation was dropped: ' + (await value()))
    await line(1)
    if ((await value()) !== 'english 2') fail('the first translation was dropped: ' + (await value()))
    // ---- three quick taps: one run, of the masked text only; hidden meanwhile
    await word(2) // סודות
    await p.click('.act-beep')
    await p.click('.act-beep')
    await p.waitForTimeout(100)
    if (!(await note()).includes('מתרגם')) fail('not waiting: ' + (await note()))
    await p.screenshot({ path: `${out}/1-translating.png` })
    // The saved file waits for it.
    has(await srt(), ['english 3 ****', 'english 1'], ['סודות', 'english 2'], 'translated again')
    const sent = await p.evaluate(() => window.__tr.slice(2))
    if (JSON.stringify(sent) !== JSON.stringify(['נדבר על XXXX.'])) fail('sent: ' + JSON.stringify(sent))
    if ((await value()) !== 'english 3 ****' || (await note()) !== '') fail('after: ' + (await value()) + ' ' + (await note()))
    await p.screenshot({ path: `${out}/2-translated.png` })
    // ---- one undo: everything as before
    await p.click('.edit-tools .undo-btn')
    await p.waitForTimeout(1500)
    if (!(await p.$(open))) await line(1)
    if ((await value()) !== 'english 2') fail('undo: ' + (await value()))
    has(await srt(), ['english 2', 'סודות'], ['****'], 'undone')
    // ---- a typed translation on the other line: hidden by the bleep, said, and shown only once approved
    await line(0)
    await p.fill(open + ' .cue-tr', 'à tout à l’heure')
    await line(1)
    await word(2)
    await p.waitForSelector('.toast:has-text("תרגום אחד שערכת ביד מוסתר")')
    await line(0)
    if (!(await p.$(open + ' .tr-approve'))) fail('a typed translation shows with no approval: ' + (await note()))
    await p.screenshot({ path: `${out}/3-said.png` })
    await p.locator(open + ' .tr-approve').evaluate((e) => e.scrollIntoView({ block: 'end' }))
    await p.waitForTimeout(5000)
    await p.screenshot({ path: `${out}/3-hidden-typed.png` })
    const theme = await p.evaluate(() => { const was = document.documentElement.dataset.theme; document.documentElement.dataset.theme = 'light'; return was })
    await p.waitForTimeout(400)
    await p.screenshot({ path: `${out}/3-hidden-typed-light.png` })
    await p.evaluate((was) => { document.documentElement.dataset.theme = was ?? 'dark' }, theme)
    await settled()
    has(await srt(), ['****'], ['tout', 'סודות'], 'typed, not approved')
    await p.click(open + ' .tr-approve')
    has(await srt(), ['tout', '****'], ['סודות'], 'approved')
    // ---- a project reopened while it waits goes on
    await line(1)
    await word(2) // off
    await p.evaluate(() => { localStorage.slow = '1' })
    await p.click('.act-beep') // on again
    await word(0) // and one more
    await p.waitForTimeout(2500)
    await p.evaluate(() => { delete localStorage.slow })
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    if ((await p.getAttribute('.tabs button[data-g=subs]', 'aria-selected')) !== 'true') await p.click('.tabs button[data-g=subs]')
    await sub('list')
    await line(1)
    await settled()
    if (!(await value()).includes('****')) fail('after reopening: ' + (await value()))
    has(await srt(), ['****'], ['סודות', 'נדבר', 'tout'], 'reopened')
    // ---- an edit while the .srt waits: asked again of what would be saved now, nothing downloaded
    // The first line's words were never bleeped: each call here is a set of bleeps it has not had, so nothing kept comes back and
    // its translation is made again (slowly).
    const slowBleep = async (k) => {
      await p.evaluate(() => { delete localStorage.slow })
      await line(0)
      await settled()
      // (A translation the line shows, to start with.)
      if (await p.$(open + ' .cue-tr-hidden')) {
        await p.click(open + ' .tr-line')
        await p.waitForFunction(() => !document.querySelector('.clip.open .cue-tr-hidden'))
      }
      await p.evaluate(() => { localStorage.slow = '1' })
      await word(k)
      await p.waitForFunction(() => document.querySelector('.clip.open .cue-tr-hidden')?.textContent.includes('מתרגם'))
    }
    // (The line's own words, each a letter short: whichever of them is bleeped, the warning is up.)
    const misspell = async () => { await line(0); await p.fill(open + ' textarea >> nth=0', 'שלו לכול') }
    let downloads = 0
    await slowBleep(0)
    p.on('download', () => downloads++)
    await sub('make')
    await p.click('.srt-save')
    await p.waitForTimeout(500)
    await sub('list')
    await misspell()
    // (Also seen from another tool: the question is a sheet over whatever is open.)
    await p.click('.tabs button:not([data-g=subs]) >> nth=0')
    await p.waitForSelector('.srt-ask', { state: 'visible', timeout: 30000 })
    if (downloads !== 0) fail('a .srt was saved without asking again')
    await p.click('.srt-ask-no')
    await p.click('.tabs button[data-g=subs]')
    await sub('list')
    await p.click('.edit-tools .undo-btn')
    // ---- the same while the video waits: the export sheet opens again with the warning, nothing exported
    await slowBleep(1)
    await p.click('button:has(.exp-label)')
    await p.click('.export-go')
    await p.waitForTimeout(500)
    await misspell()
    await p.waitForSelector('.export-sheet .mask-warn-ok', { timeout: 30000 })
    if (!(await p.$('.editor'))) fail('the video was exported without asking again')
    await F.closeSheet(p)
    await p.click('.edit-tools .undo-btn')
    // ---- an MP3 has no text: it does not wait
    await slowBleep(0)
    await p.click('button:has(.exp-label)')
    await p.click('.export-sheet .export-more > summary')
    await p.click('.export-sheet .export-mp3')
    // (A translation that takes longer than the wait for it: the MP3 is there all the same.)
    await p.evaluate(() => { localStorage.slow = '120000' })
    await p.click('.export-go')
    await p.waitForSelector('.done-file', { timeout: 14000 })
    // ---- a translation asked for again forgets the earlier ones; a deleted one stays deleted, also while one waits
    await p.evaluate(() => { delete localStorage.slow })
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    if ((await p.getAttribute('.tabs button[data-g=subs]', 'aria-selected')) !== 'true') await p.click('.tabs button[data-g=subs]')
    const translateAgain = async () => {
      await sub('make')
      const n = await p.evaluate(() => window.__tr.length)
      await p.click('.translate-go')
      await p.waitForFunction((was) => window.__tr.length >= was + 2, n)
      await p.waitForTimeout(1500)
      await sub('list')
    }
    const toggle = async () => { await line(1); await word(2); await settled(); await p.waitForTimeout(300) }
    await translateAgain()
    await toggle()
    await toggle() // that set of bleeps and back: there is something kept now
    await translateAgain()
    const asked = await p.evaluate(() => window.__tr.length)
    await toggle()
    if ((await p.evaluate(() => window.__tr.length)) === asked) fail('a translation from before the new one came back: ' + (await value()))
    await toggle()
    await translateAgain()
    // ---- what is typed while the whole video is being translated stays
    await p.evaluate(() => { localStorage.slow = '3000' })
    await sub('make')
    await p.click('.translate-go')
    await sub('list')
    await line(0)
    await p.fill(open + ' .cue-tr', 'my own careful words')
    await p.waitForTimeout(10000)
    if ((await value()) !== 'my own careful words') fail('the answer replaced what was typed: ' + (await value()))
    await p.evaluate(() => { delete localStorage.slow })
    await translateAgain()
    await p.evaluate(() => { localStorage.slow = '1' })
    await line(1)
    await word(2) // waits
    await sub('make')
    await p.click('button:has-text("מחק את התרגום")')
    await p.waitForTimeout(10000)
    await sub('list')
    has(await srt(), ['****'], ['english'], 'deleted while waiting')
    console.log('retranslate-ui ok')
  } catch (e) {
    console.log(logs.slice(-20).join('\n'))
    if (p) await p.screenshot({ path: `${out}/fail.png` }).catch(() => {})
    console.log('FAIL', e.message, e.stack.split('\n').filter((l) => l.includes('retranslate-ui')).join(' '))
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
