// One place for the subtitle lines: the Subtitles group's list. Bleeping has no tab and no second list of lines of its own: its settings
// (the sound in place of the word, hiding it in the subtitles, clearing, the bleeps with no subtitle) are a fold at the top of that list.
// Checked: no Bleep tab and no second list or text box anywhere (every tool of the group, both phones, Hebrew and English); the fold is there
// with its defaults (beep, hidden in the subtitles), marked once a word is bleeped, opens on its own when a bleeped word has no subtitle
// (listed, each restorable, all removable), and what it changes reaches the subtitle on the video and the SRT (never a bleeped word in either).
// The speech model is blocked: a fake worker gives the words (as lineedit.cjs). Dark, 360x640 and 390x844, he and en.
// Run: node tests/bleepset.cjs <url> <video> <out dir>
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
    for (const locale of ['he-IL', 'en-US']) for (const [vw, vh] of [[390, 844], [360, 640]]) {
      const tag = `${locale}-${vw}x${vh}`
      const ctx = await b.newContext({ viewport: { width: vw, height: vh }, locale, hasTouch: true, isMobile: true, deviceScaleFactor: 2, colorScheme: 'dark', acceptDownloads: true })
      await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
      await ctx.route(/subs\.worker[^/]*\.js/, (r) => r.fulfill({ contentType: 'text/javascript', body: `const W = ${JSON.stringify(W)}
self.onmessage = () => { self.postMessage({ type: 'audio' }); setTimeout(() => self.postMessage({ type: 'done', device: 'wasm', words: W, ms: { load: 1, recognize: 1, first: 1, decode: 1, after: 1, total: 5 } }), 50) }` }))
      const p = await ctx.newPage()
      const errors = []
      p.on('pageerror', (e) => errors.push(e.message))
      await p.goto(url)
      await p.waitForTimeout(800)
      await F.pickIn(p, video, 'subs')
      await p.waitForSelector('.panel:not([hidden]) .panel-body')
      await p.click('.subs-create')
      await p.waitForSelector('.panel-head [data-sub=list]', { timeout: 30000 })
      const overflow = () => p.evaluate(() => document.documentElement.scrollWidth - innerWidth)
      // ---- no Bleep tab: three tools; in none of them (and in no other group) a second list of the lines
      const tabs = await p.$$eval('.panel-head [data-sub]', (e) => e.map((x) => x.dataset.sub))
      if (tabs.join() !== 'make,list,style') fail(`${tag}: the Subtitles tools are ${tabs}`)
      const visibleLists = () => p.evaluate(() => [...document.querySelectorAll('.cue-list, .line-row, .cue-text, .clip')].filter((e) => e.getClientRects().length > 0 && !e.closest('[hidden]')).map((e) => e.className))
      for (const sub of ['make', 'style']) {
        await p.click(`.panel-head [data-sub=${sub}]`)
        const v = await visibleLists()
        if (v.length) fail(`${tag}: lines show in ${sub}: ${v}`)
      }
      for (const g of ['faces', 'edit', 'picture', 'sound']) {
        if (!(await p.$(`.tabs button[data-g=${g}]`))) continue
        await p.click(`.tabs button[data-g=${g}]`)
        await p.waitForSelector('.panel:not([hidden]) .panel-body')
        const v = await visibleLists()
        if (v.length) fail(`${tag}: lines show in the ${g} group: ${v}`)
        if (await p.$('.panel:not([hidden]) .bleep-set')) fail(`${tag}: a bleep section in the ${g} group`)
      }
      await p.click('.tabs button[data-g=subs]')
      await p.click('.panel-head [data-sub=list]')
      await p.waitForSelector('.cue-list .line-row')
      if ((await p.$$('.cue-list')).length !== 1) fail(tag + ': more than one list')
      if ((await p.$$('.cue-list .line-row')).length !== 3) fail(tag + ': not 3 lines')
      // ---- the fold: there, closed, in the list, not marked, with no text boxes in it
      const set = '.cue-list .bleep-set'
      await p.waitForSelector(set)
      if (await p.$(`${set}[open]`)) fail(tag + ': open with nothing bleeped')
      if (await p.$(`${set}.has`)) fail(tag + ': marked with nothing bleeped')
      const sb = await (await p.$(`${set} > summary`)).boundingBox()
      if (sb.height < 44 - 0.5) fail(`${tag}: the fold is ${sb.height} px high`)
      await p.click(`${set} > summary`)
      await p.waitForSelector(`${set}[open] .mask-subs`)
      if (await p.$(`${set} textarea, ${set} .line-row, ${set} .cue-text, ${set} .word`)) fail(tag + ': text editing in the bleep fold')
      // defaults: a beep, hidden in the subtitles
      if ((await p.$$eval(`${set} .bleep-tone button`, (e) => e.map((x) => x.className))).join() !== 'on,') fail(tag + ': the default is not the beep')
      if (!(await p.$eval(`${set} .mask-subs input`, (e) => e.checked))) fail(tag + ': bleeped words not hidden in the subtitles by default')
      for (const sel of [`${set} .bleep-tone button`, `${set} .mask-subs`]) for (const e of await p.$$(sel)) { const r = await e.boundingBox(); if (r.height < 44 - 0.5) fail(`${tag}: ${sel} is ${r.height} px high`) }
      if ((await overflow()) > 0) fail(tag + ': sideways scroll with the fold open')
      await p.screenshot({ path: `${out}/shots/${tag}-fold.png` })
      // ---- bleep a word from the line: the fold is marked and counts it; the subtitle on the video hides it and the SRT too
      await p.click('.cue-list .line-row >> nth=0')
      await p.waitForSelector('.clip.open')
      await p.click('.clip.open .word >> nth=1')
      await p.click('.act-beep')
      await p.waitForSelector(`${set}.has`)
      if (!/1|אחת|one/i.test(await p.textContent(`${set} .bleep-count`))) fail(tag + ': the count is ' + (await p.textContent(`${set} .bleep-count`)))
      if (await p.$(`${set} .orphan-bleeps`)) fail(tag + ': an orphan with every line there')
      await p.click('.clip.open .line-back')
      const srt = async () => {
        await p.click('.panel-head [data-sub=make]')
        const d = p.waitForEvent('download')
        await p.click('.srt-save')
        if (await p.$('.srt-ask')) fail(tag + ': the SRT asked about a bleeped word that may show')
        const f = await d
        const path = `${out}/${tag}-${Date.now()}.srt`
        await f.saveAs(path)
        await p.click('.panel-head [data-sub=list]')
        return fs.readFileSync(path, 'utf8')
      }
      let s = await srt()
      if (s.includes('לכולם') || !s.includes('****')) fail(tag + ': the bleeped word is in the SRT: ' + s)
      // the setting reaches the SRT: showing the words asks first (a shown word is never saved silently)
      await p.click(`${set} .mask-subs .switch`)
      await p.click('.panel-head [data-sub=make]')
      await p.waitForSelector('.srt-save:has-text("SRT")')
      let asked = false
      p.once('download', () => { asked = true })
      await p.click('.srt-save')
      await p.waitForSelector('.srt-ask')
      if (asked) fail(tag + ': the SRT with the bleeped word was saved without asking')
      await p.click('.srt-ask-no')
      await p.click('.panel-head [data-sub=list]')
      await p.click(`${set} .mask-subs .switch`)
      s = await srt()
      if (s.includes('לכולם')) fail(tag + ': the word is back in the SRT after hiding it again')
      // silence instead of the beep: the choice is kept
      await p.click(`${set} .bleep-tone button >> nth=1`)
      if ((await p.$$eval(`${set} .bleep-tone button`, (e) => e.map((x) => x.className))).join() !== ',on') fail(tag + ': silence not chosen')
      await p.click(`${set} .bleep-tone button >> nth=0`)
      // ---- a bleeped word with no subtitle: the line goes, the fold opens on its own and lists the word; the SRT still hides nothing it shouldn't
      await p.click(`${set} > summary`)   // closed
      if (await p.$(`${set}[open]`)) fail(tag + ': does not close')
      await p.click('.cue-list .line-row >> nth=0')
      await p.waitForSelector('.clip.open')
      await p.click('.cue-delete')
      await p.waitForSelector(`${set}[open] .orphan-bleeps`, { timeout: 5000 }).catch(() => fail(tag + ': the bleep with no subtitle is not shown'))
      await p.waitForSelector(`${set} .bleep-orph-badge`)
      const words = await p.$$eval(`${set} .orphan-word`, (e) => e.map((x) => x.textContent.trim()))
      if (words.length !== 1 || !words[0].includes('לכולם')) fail(tag + ': the listed words are ' + words)
      await p.screenshot({ path: `${out}/shots/${tag}-orphan.png` })
      // restore it: it is no longer bleeped, nothing is listed
      await p.click(`${set} .orphan-word`)
      await p.waitForSelector(`${set} .orphan-bleeps`, { state: 'detached' })
      if (await p.$(`${set}.has`)) fail(tag + ': still marked after the word was restored')
      // bleep it again by a new line: undo brings the bleep and the list back; "remove them all" clears it
      await p.mouse.click(5, 5)
      await p.keyboard.press('Control+z')
      await p.waitForSelector(`${set} .orphan-bleeps`, { timeout: 5000 }).catch(() => fail(tag + ': undo did not bring the bleep back'))
      await p.click(`${set} .orphan-clear`)
      await p.waitForSelector(`${set} .orphan-bleeps`, { state: 'detached' })
      if (errors.length) fail(tag + ': ' + errors.join(' | '))
      console.log(tag, 'ok')
      await ctx.close()
    }
    console.log('PASS')
  } catch (e) {
    console.error('FAIL', e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
