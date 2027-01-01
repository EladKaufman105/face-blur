// A subtitle edited so that a bleeped word of it is in none of its words: the editor says so (an alert, a mark on the
// timeline), exporting asks first, and A subtitle deleted leaves
// its bleeped words (they stay bleeped) which the subtitles tab lists. The words come from a saved project, as in cues.cjs.
// Run: node tests/maskwarn.cjs <url> <video with speech> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out, device] = process.argv
const PHONE = false
const A = `1\n00:00:01,000 --> 00:00:03,000\nשלום לכולם\n\n2\n00:00:04,000 --> 00:00:06,000\nהיום נדבר\n\n3\n00:00:08,000 --> 00:00:09,000\nתודה רבה\n`
const WORDS = [['שלום', 1, 1.5], ['לכולם', 1.6, 2.5], ['היום', 4, 4.5], ['נדבר', 4.6, 5.5], ['תודה', 8, 8.4], ['רבה', 8.5, 9]].map(([text, start, end]) => ({ text: ' ' + text, start, end }))

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  fs.writeFileSync(`${out}/a.srt`, A)
  const b = await chromium.launch()
  const ctx = await b.newContext(PHONE ? { viewport: { width: 393, height: 852 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL' } : { viewport: { width: 1366, height: 860 }, locale: 'he-IL' })
  const p = await ctx.newPage()
  const logs = []
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  const fail = (m) => { throw new Error(m) }
  const cues = () => p.evaluate(() => [...document.querySelectorAll('.tl-cue')].map((e) => ({ id: Number(e.dataset.id), a: Number(e.dataset.a), b: Number(e.dataset.b), text: e.textContent, on: e.classList.contains('on') })))
  const seek = async (t) => { await p.evaluate((t) => { const v = document.querySelector('video'); v.pause(); v.currentTime = t }, t); await p.waitForTimeout(400) }
  const near = (x, y, tol = 0.06) => Math.abs(x - y) <= tol
  const tap = (sel) => (PHONE ? p.tap(sel) : p.click(sel))
  const timeline = async () => { if (PHONE && (await p.$('.panel:not([hidden])'))) await tap('.panel-close') }
  const undo = async () => { await tap('.edit-tools .undo-btn') }
  const sideways = () => p.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
  const select = async (k) => { await tap(`.tl-cue >> nth=${k}`); await p.waitForTimeout(300) }
  try {
    await p.goto(url)
    await p.waitForTimeout(800)
    await F.pickIn(p, video, 'subs')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.setInputFiles('.srt-import input', `${out}/a.srt`)
    await p.waitForSelector('.cue-list .clip')
    await p.waitForTimeout(2500)
    await p.click(PHONE ? '.back-btn' : '.editor .btn.ghost >> nth=0')
    await p.waitForSelector('.project', { timeout: 10000 })
    // Give the saved project words and a bleeped word (the first).
    const save = (extra) => p.evaluate(async (extra) => {
      const name = (await indexedDB.databases()).map((d) => d.name).find((n) => /projects/.test(n))
      const db = await new Promise((res, rej) => { const r = indexedDB.open(name); r.onsuccess = () => res(r.result); r.onerror = () => rej(r.error) })
      await new Promise((res, rej) => {
        const t = db.transaction('state', 'readwrite')
        const s = t.objectStore('state')
        const c = s.openCursor()
        c.onsuccess = () => { const cur = c.result; if (!cur) return; cur.update({ ...cur.value, ...extra }); cur.continue() }
        t.oncomplete = res; t.onerror = () => rej(t.error)
      })
      db.close()
    }, extra)
    await save({ words: WORDS, bleeped: [0] })
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.waitForTimeout(1200)
    await timeline()
    await p.waitForSelector('.tl-cue')
    let c = await cues()
    if (c.length !== 3) fail('the timeline has ' + c.length + ' subtitles')
    if (c.some((x) => x.on)) fail('a subtitle is selected before any tap')
    if (await p.$('.cue-bar')) fail('the subtitle bar shows with nothing selected')
    await p.waitForSelector('.tl-cue.warn', { state: 'detached', timeout: 1000 }).catch(() => {})
    if (await p.$('.mask-warn')) fail('a warning with nothing edited')
    // Edited so the bleeped word (the first) is gone and the count no longer fits: a warning.
    await select(0)
    await p.waitForSelector('.cue-props .cue-prop-text')
    await p.fill('.cue-props .cue-prop-text', 'ברכה לכולם ועוד')
    await p.waitForSelector('.mask-warn', { timeout: 3000 })
    if ((await p.$$('.tl-cue.warn')).length !== 1) fail('the subtitle is not marked on the timeline')
    if (!(await p.$('.cue-props .cue-mask-warn'))) fail('no warning in the subtitle bar')
    // Typing the word back (anywhere) masks it by itself and takes the warning away.
    await p.fill('.cue-props .cue-prop-text', 'ברכה שלום לכולם ועוד')
    await p.waitForFunction(() => !document.querySelector('.mask-warn'), null, { timeout: 3000 })
    if (!(await cues())[0].text.includes('ברכה ****')) fail('the retyped word is not masked: ' + (await cues())[0].text)
    // The warning again, and the export asks first.
    await p.fill('.cue-props .cue-prop-text', 'ברכה לכולם ועוד')
    await p.waitForSelector('.mask-warn')
    await p.click('.export-bar .btn.primary')
    await p.waitForSelector('.export-go')
    if (!(await p.$eval('.export-go', (e) => e.disabled))) fail('exporting is not blocked with a subtitle that may show a bleeped word')
    // The gate is in the sheet's footer with the button (never in the options' scroll, where it could be scrolled away).
    if (!(await p.$('.export-foot .mask-warn-note')) || !(await p.$('.export-foot .export-go'))) fail('the mask warning and the button are not in the export footer')
    if (await p.$('.sheet-body .mask-warn-note, .sheet-body .export-go')) fail('the mask warning or the button is inside the scrolling body')
    await p.check('.mask-warn-ok')
    if (await p.$eval('.export-go', (e) => e.disabled)) fail('confirming does not unblock the export')
    await p.press('body', 'Escape')
    await p.waitForSelector('.export-go', { state: 'detached' })
    await p.screenshot({ path: `${out}/1_warn.png` })
    // "Save subtitles (SRT)" asks first too, in this order: the Subtitles tab, its save button, the question (with the mask text, and no
    // file yet), "no", and after the text is fixed the file goes with no question.
    const downloads = []
    p.on('download', (d) => downloads.push(d.suggestedFilename()))
    await tap('.tabs button[data-g=subs]')
    await p.waitForSelector('.srt-save', { timeout: 5000 })
    await p.click('.srt-save')
    await p.waitForSelector('.srt-ask', { timeout: 3000 }).catch(() => fail('the SRT save did not ask with a subtitle that may show a bleeped word'))
    if (!/עלולה להיראות גם בקובץ/.test(await p.textContent('.srt-ask'))) fail('the SRT question does not say what may show: ' + (await p.textContent('.srt-ask')))
    await p.waitForTimeout(500)
    if (downloads.length) fail('a file was saved before the question was answered: ' + downloads)
    await p.click('.srt-ask-no')
    await p.waitForSelector('.srt-ask', { state: 'detached', timeout: 3000 })
    if (downloads.length) fail('a file was saved after "no": ' + downloads)
    // Fixed back: the warning goes, and the file is saved at once, with no question.
    // (The computer's and the tablet's layout: opening the Subtitles group put its tools where the line's properties were.)
    if (!(await p.$('.cue-props'))) await select(0)
    await p.fill('.cue-props .cue-prop-text', 'שלום לכולם')
    await p.waitForFunction(() => !document.querySelector('.mask-warn'))
    await tap('.tabs button[data-g=subs]')
    await p.click('.srt-save')
    for (let i = 0; i < 20 && !downloads.length; i++) await p.waitForTimeout(100)
    if (!downloads.some((n) => /\.srt$/.test(n))) fail('the SRT was not saved after the text was fixed')
    if (await p.$('.srt-ask')) fail('the SRT save asked with nothing that may show')
    // Deleting the subtitle with the bleeped word leaves the bleep: the notice, and the tab lists it.
    await select(0)
    await tap('.cue-delete')
    await p.waitForSelector('.toast')
    if (!/מצופצפת/.test(await p.textContent('.toast'))) fail('no notice of the bleep that stays: ' + (await p.textContent('.toast')))
    await tap('.tabs button[data-g=subs]')
    await p.click('.panel-head [data-sub=list]').catch(() => {})
    await p.waitForSelector('.orphan-bleeps', { timeout: 5000 })
    await p.click('.orphan-clear')
    await p.waitForSelector('.orphan-bleeps', { state: 'detached' })
    // Shortening one line makes another one warn, though that one did not change: line 1 is on screen for the bleeped word, line 2 (typed
    // into) appears while it is still said. "End here" before the word on line 1: line 2 is marked in the list and blocks the export.
    await p.click('.editor .btn.ghost >> nth=0')
    await p.waitForSelector('.project', { timeout: 10000 })
    await save({ words: [{ text: ' שלום', start: 1, end: 1.5 }, { text: ' כהן', start: 4.5, end: 4.9 }], bleeped: [1], cues: [{ id: 1, start: 3.5, end: 4.7, text: 'שלום', wi: [1] }, { id: 2, start: 4.7, end: 7, text: 'קאן', wi: [] }] })
    await p.reload()
    await p.waitForSelector('.project')
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.waitForSelector('.tl-cue')
    await p.waitForTimeout(1200)
    const listWarns = () => p.evaluate(() => [...document.querySelectorAll('.cue-list [data-cue]')].filter((e) => e.querySelector('.cue-mask-warn')).map((e) => Number(e.dataset.cue)))
    const blocked = async () => {
      await p.click('.export-bar .btn.primary')
      await p.waitForSelector('.export-go')
      const is = await p.$eval('.export-go', (e) => e.disabled)
      // (The close button, not Escape: the sheet listens for the key only once its effect ran, which may be after it is found.)
      await p.click('.sheet-back .icon-btn')
      await p.waitForSelector('.export-go', { state: 'detached' })
      return is
    }
    const openList = async () => { await tap('.tabs button[data-g=subs]'); await p.click('.panel-head [data-sub=list]').catch(() => {}); await p.waitForSelector('.cue-list [data-cue]') }
    await openList()
    if ((await listWarns()).length || (await p.$('.mask-warn'))) fail('a warning while line 1 is on screen for the word')
    if (await blocked()) fail('the export is blocked with nothing to show')
    await select(0)
    await seek(4.2)
    await tap('.cue-end')
    await p.waitForSelector('.mask-warn', { timeout: 3000 }).catch(() => fail('no warning after line 1 was shortened off the word'))
    await openList()
    if (JSON.stringify(await listWarns()) !== '[2]') fail('the list marks ' + JSON.stringify(await listWarns()) + ', not line 2')
    if (!(await blocked())) fail('exporting is not blocked after line 1 was shortened')
    await undo()
    await p.waitForFunction(() => !document.querySelector('.mask-warn'), null, { timeout: 3000 }).catch(() => fail('the warning stays after undo'))
    await openList()
    if ((await listWarns()).length) fail('line 2 stays marked after undo')
    if (await blocked()) fail('the export stays blocked after undo')
    console.log('PASS')
  } catch (e) {
    await p.screenshot({ path: `${out}/failure.png` }).catch(() => {})
    console.log(logs.filter((l) => !/adapters|GL Driver/.test(l)).slice(-10).join('\n'))
    console.error('FAIL', e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
