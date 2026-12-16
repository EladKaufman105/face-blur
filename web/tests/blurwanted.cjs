// Face blur is never reported as protecting what it did not search, and never silently turns off:
//  1. a blur added by hand with the faces never searched is a "check" ("faces weren't searched"), never "protected", and the export warns; a detection
//     that then fails is "blocked" (whatever blurs there are), the export warns, and the done screen does not speak of faces; a later detection that works clears it;
//  2. a template with blur applied while a detection runs with another choice restarts it with the template's (what is recorded is what ran), and the
//     export stays blocked all along;
//  3. blur asked for and a page that goes away mid-detection (a reload stands in for the browser closing the tab): the project says so in the list, and
//     opens "blocked" (detection didn't finish, the faces are not blurred), with the export warning.
//  4. undoing the first detection (the toast's Undo) returns to "faces not searched" (check, the export warns), never "protected"; redo brings protected back.
// Run: node tests/blurwanted.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const strip = (p) => p.evaluate(() => { const s = document.querySelector('.status-strip'); return s ? { state: s.dataset.state, text: s.textContent } : null })

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const page = async () => {
    const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL' })).newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url)
    await p.waitForTimeout(800)
    return p
  }
  const exportWarns = async (p, sel, what) => {
    await p.click('.export-bar .btn.primary')
    await p.waitForSelector('.export-go')
    if (!(await p.$(sel))) fail(what + ': the export sheet does not warn')
  }
  try {
    // ---- 1. a blur by hand, faces never searched; then a detection that fails
    let p = await page()
    let failing = false
    await p.route(/analyze\.worker[^/]*\.js(\?.*)?$/, (r) => (failing ? r.abort() : r.continue()))
    await F.openEditor(p, video)
    await F.openFaces(p)
    await p.click('.add-blur')
    const box = await p.locator('.screen canvas >> nth=0').boundingBox()
    await p.mouse.click(box.x + box.width * 0.06, box.y + box.height * 0.08)
    await p.waitForSelector('.tl-face.manual', { timeout: 300000 })
    await p.waitForFunction(() => !document.querySelector('.ctx-bar .progress') && !document.querySelector('.add-blur[disabled]'), null, { timeout: 300000 })
    let s = await strip(p)
    if (s.state !== 'check' || !s.text.includes('לא נסרקו')) fail('a blur by hand and no search: the strip says ' + JSON.stringify(s))
    await exportWarns(p, '.unsearched-warning', 'a blur by hand and no search')
    await F.closeSheet(p)
    failing = true
    await p.click('.status-fix')
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'blocked', null, { timeout: 60000 })
    s = await strip(p)
    if (s.state !== 'blocked' || !s.text.includes('הזיהוי לא הסתיים')) fail('a failed detection with a blur by hand: the strip says ' + JSON.stringify(s))
    await exportWarns(p, '.unsearched-warning', 'a failed detection with a blur by hand')
    await p.click('.export-go')
    await p.waitForSelector('.result video, .card.error', { timeout: 300000 })
    if (await p.$('.card.error')) fail('the export failed: ' + (await p.textContent('.card.error')))
    if (await p.$('.face-count')) fail('the done screen speaks of faces after a failed detection')
    console.log('1a: a blur by hand is "check"; a failed detection is "blocked"; the export warns; the done screen claims nothing')
    // Back to the editor: a detection that works clears it.
    p = await page()
    failing = false
    await p.route(/analyze\.worker[^/]*\.js(\?.*)?$/, (r) => r.continue())
    await F.openEditor(p, video)
    await F.runDetect(p, { wait: false })
    await F.waitDetected(p)
    s = await strip(p)
    if (!['ok', 'check', 'blocked'].includes(s.state) || s.text.includes('לא הסתיים') || s.text.includes('לא נסרקו')) fail('after a detection that worked: ' + JSON.stringify(s))
    console.log('1b: a detection that works leaves no "unsearched" state:', s.state)

    // ---- 2. a template with its own detection applied while another one runs
    p = await page()
    await F.openEditor(p, video)
    await F.chooseDetect(p, { mode: 'fast' })
    await p.click('.status-on')
    await F.waitDetected(p)
    await p.click('.template-btn')
    await p.waitForSelector('.template-sheet .save-template-btn')
    await p.click('.save-template-btn')
    await p.fill('.tpl-name-in', 'מהיר')
    await p.click('.save-template-go')
    await p.waitForSelector('.save-template', { state: 'detached', timeout: 10000 })
    const id = await p.evaluate(() => new Promise((resolve) => indexedDB.databases().then((dbs) => { const r = indexedDB.open(dbs.find((x) => x.name.endsWith('-templates')).name); r.onsuccess = () => { const g = r.result.transaction('user').objectStore('user').getAllKeys(); g.onsuccess = () => resolve(g.result[0]) } })))
    if (!id) fail('the template was not saved')
    // (The same browser context: the saved template is in its storage.)
    const ctx2 = p.context()
    await p.close()
    p = await ctx2.newPage()
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url)
    await p.waitForTimeout(800)
    await F.openEditor(p, video)
    await p.click('.status-on')
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    await F.applyTemplate(p, id)
    const seen = []
    for (let i = 0; i < 1200; i++) {
      const q = await p.evaluate(() => ({ st: document.querySelector('.status-strip')?.dataset.state, off: document.querySelector('.export-bar .btn.primary')?.disabled }))
      if (seen[seen.length - 1] !== q.st) seen.push(q.st)
      if (q.st === 'detecting' && !q.off) fail('the export is enabled while the detection runs')
      if (q.st !== 'detecting') break
      await p.waitForTimeout(250)
    }
    console.log('states while the template ran:', seen.join(' > '))
    if (seen.some((x) => x !== 'detecting' && x !== seen[seen.length - 1]) || seen[0] !== 'detecting') fail('the strip left "detecting" in between: ' + seen.join(' > '))
    if (!(await p.$('.detect-fast'))) fail("the template's fast detection did not run (no fast notice): the recorded detection is not what ran")
    console.log('2: the template restarted the running detection with its own choice (fast); export stayed blocked')

    // ---- 3. blur asked for, the page goes away mid-detection
    p = await page()
    await F.openEditor(p, video)
    await p.click('.status-on')
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    await p.waitForTimeout(2500)
    await p.goto(url)
    await p.waitForSelector('.project', { timeout: 20000 })
    const pills = await p.$$eval('.project .ppill', (e) => e.map((x) => x.dataset.kind + ':' + x.textContent))
    if (!pills.some((x) => x.startsWith('unfinished:'))) fail('the project list presents the project as fine: ' + JSON.stringify(pills))
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    s = await strip(p)
    if (s.state !== 'blocked' || !s.text.includes('הזיהוי לא הסתיים')) fail('the reopened project: the strip says ' + JSON.stringify(s))
    await exportWarns(p, '.no-blur-warning', 'the reopened project')
    await F.closeSheet(p)
    // Detect again from the strip: it runs, and the project is whole.
    await p.click('.status-fix')
    await F.waitDetected(p)
    s = await strip(p)
    if (s.text.includes('לא הסתיים')) fail('after detecting again: ' + JSON.stringify(s))
    console.log('3: reopened mid-detection: listed as unfinished, "blocked" in the editor, the export warns, Detect again works')

    // ---- 4. undo past the first detection
    p = await page()
    await F.openEditor(p, video)
    await F.openFaces(p)
    await p.click('.add-blur')
    const box4 = await p.locator('.screen canvas >> nth=0').boundingBox()
    await p.mouse.click(box4.x + box4.width * 0.06, box4.y + box4.height * 0.08)
    await p.waitForSelector('.tl-face.manual', { timeout: 300000 })
    await p.waitForFunction(() => !document.querySelector('.ctx-bar .progress') && !document.querySelector('.add-blur[disabled]'), null, { timeout: 300000 })
    s = await strip(p)
    if (s.state !== 'check' || !s.text.includes('לא נסרקו')) fail('4: a blur by hand and no search: ' + JSON.stringify(s))
    await p.click('.status-fix')
    await F.waitDetected(p)
    await p.waitForSelector('.rerun-undo', { timeout: 30000 })
    await p.click('.rerun-undo')
    await p.waitForTimeout(500)
    s = await strip(p)
    if (s.state === 'ok' || s.state === 'detecting' || !s.text.includes('לא נסרקו')) fail('4: after Undo of the detection the strip says ' + JSON.stringify(s))
    await exportWarns(p, '.unsearched-warning', '4: after Undo of the detection')
    await F.closeSheet(p)
    await p.keyboard.press('Control+Shift+Z')
    await p.waitForTimeout(500)
    s = await strip(p)
    if (s.text.includes('לא נסרקו') || s.text.includes('לא הסתיים')) fail('4: after redo the strip still says not searched: ' + JSON.stringify(s))
    if (!['ok', 'check'].includes(s.state)) fail('4: after redo: ' + JSON.stringify(s))
    // Undo with Ctrl+Z too, and a project that had no blur before: back to off.
    await p.keyboard.press('Control+z')
    await p.waitForTimeout(500)
    s = await strip(p)
    if (s.state === 'ok' || !s.text.includes('לא נסרקו')) fail('4: Ctrl+Z: ' + JSON.stringify(s))
    p = await page()
    await F.openEditor(p, video)
    await p.click('.status-on')
    await F.waitDetected(p)
    await p.waitForSelector('.rerun-undo', { timeout: 30000 }).catch(() => {})
    if (await p.$('.rerun-undo')) {
      await p.click('.rerun-undo')
      await p.waitForTimeout(500)
      s = await strip(p)
      if (s.state !== 'off') fail('4: undo of the first detection with no blur by hand: ' + JSON.stringify(s))
    }
    console.log('4: undoing the first detection is "not searched" (export warns), redo is protected again, with no blur by hand it is off')
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
