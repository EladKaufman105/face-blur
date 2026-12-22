// The bleep fold's polish: (1) bleeps with no subtitles at all (every subtitle deleted) are still reachable: the fold (sound, restore, clear) is in the
// Create tool; (2) with hiding in the subtitles off the closed fold says "shown in subtitles"; (3) the export sheet's link opens Subtitles > Text with the
// fold open and in view (it says the same when the words are shown). The speech model is blocked: a fake worker gives the words (as bleepset.cjs).
// Run: node tests/bleepfold.cjs <url> <video> <out dir>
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
    for (const locale of ['he-IL']) for (const [vw, vh] of [[390, 844], [360, 640]]) {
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
      const set = '.bleep-set'
      await p.click('.panel-head [data-sub=list]')
      await p.waitForSelector('.cue-list .line-row')
      await p.click(`${set} > summary`)
      // ---- the mark: hiding off says "shown in subtitles" in the closed summary; on again, it goes
      if (await p.$(`${set} .bleep-shown-badge`)) fail(tag + ': marked as shown with the default')
      await p.click(`${set} .mask-subs .switch`)
      await p.click(`${set} > summary`)
      await p.waitForSelector(`${set}:not([open])`)
      if (!(await p.isVisible(`${set} .bleep-shown-badge`))) fail(tag + ': no "shown in subtitles" mark in the closed fold')
      const bb = await (await p.$(`${set} .bleep-shown-badge`)).boundingBox()
      if (bb.x < 0 || bb.x + bb.width > vw + 1) fail(tag + ': the mark is out of the screen')
      if ((await overflow()) > 0) fail(tag + ': sideways scroll with the mark')
      await p.screenshot({ path: `${out}/shots/${tag}-shown-mark.png` })
      await p.click(`${set} > summary`)
      await p.click(`${set} .mask-subs .switch`)
      await p.click(`${set} > summary`)
      if (await p.$(`${set} .bleep-shown-badge`)) fail(tag + ': the mark stays after hiding again')
      // ---- the export sheet's link opens the fold
      await p.click('.cue-list .line-row >> nth=0')
      await p.click('.clip.open .word >> nth=1')
      await p.click('.act-beep')
      await p.click('.clip.open .line-back')
      const openExport = async () => { await p.click('.export-bar .btn.primary'); await p.waitForSelector('.export-sheet .export-bleeps-open', { timeout: 5000 }) }
      await p.click('.tabs button[data-g=picture]')
      await openExport()
      if (await p.$('.export-sheet .export-bleeps b, .export-sheet .export-bleeps strong')) fail(tag + ': shown mark in the sheet with hiding on')
      await p.screenshot({ path: `${out}/shots/${tag}-export-link.png` })
      await p.click('.export-bleeps-open')
      await p.waitForSelector('.export-sheet', { state: 'detached' })
      await p.waitForSelector('.panel-head [data-sub=list][aria-selected=true]')
      await p.waitForSelector(`.cue-list ${set}[open] .mask-subs`, { timeout: 5000 })
      await p.waitForTimeout(400)
      const bx = await (await p.$(`${set} > summary`)).boundingBox()
      if (bx.y < 0 || bx.y > vh) fail(tag + ': the fold is not in view after the link: ' + bx.y)
      // with hiding off the sheet says so
      await p.click(`${set} .mask-subs .switch`)
      await openExport()
      if (!(await p.isVisible('.export-sheet .export-bleeps strong'))) fail(tag + ': the sheet does not say the bleeped words are shown')
      await F.closeSheet(p)   // (the key handler is attached a moment after the sheet shows: one Escape pressed at once can be lost)
      await p.waitForSelector('.export-sheet', { state: 'detached' })
      await p.click(`${set} .mask-subs .switch`)
      // ---- bleeps with no subtitles: delete them all; the fold is still reachable (Create tool), the bleep still counts, restore and clear work
      await p.click('.panel-head [data-sub=make]')
      await p.click('.panel-body .btn:has-text("מחק כתוביות")')
      await p.waitForSelector(`.subs-start ${set}[open] .orphan-bleeps`, { timeout: 5000 }).catch(() => fail(tag + ': the bleeps with no subtitles are out of reach'))
      if (await p.$('.cue-list')) fail(tag + ': a list of lines with no subtitles')
      if (!(await p.$(`${set}.has`))) fail(tag + ': not marked')
      await p.click(`${set} .bleep-tone button >> nth=1`)
      await p.screenshot({ path: `${out}/shots/${tag}-nocues.png` })
      await openExport().catch(async () => { await p.click('.export-bar .btn.primary').catch(() => {}) })
      if (await p.$('.export-sheet .export-bleeps-open')) { await p.click('.export-bleeps-open'); await p.waitForSelector('.export-sheet', { state: 'detached' }); await p.waitForSelector(`.subs-start ${set}[open]`) }
      await p.click(`${set} .orphan-word`)
      await p.waitForSelector(`${set} .orphan-bleeps`, { state: 'detached' })
      await p.keyboard.press('Control+z')
      await p.waitForSelector(`${set} .orphan-bleeps`, { timeout: 5000 })
      await p.click(`${set} .bleep-clear`)
      await p.waitForSelector(`${set}.has`, { state: 'detached' })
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
