// The "check these faces" notice:
//  1. a lighter detection says it once, with a close button (44 px); closed, it stays closed after the project is reopened;
//  2. running detection again brings it back;
//  3. suspected holes (the saved blurs replaced with ones that stop and come back): the line says how many places are left, each tap of
//     "check" goes to the next one, after the last it is done, and stays done after a reopen; the export sheet's faces line says
//     the places left, and no more after them;
//  4. what says faces are not blurred (all off, some people off) has no close button; holes are said before "some are off";
//  5. a saved blur's guessed boxes (lib/cover.ts) are drawn in the preview and burned into the export.
// Run: node tests/checknotice.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const { execFileSync } = require('child_process')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
const strip = (p) => p.evaluate(() => { const s = document.querySelector('.status-strip:not(.task)'); if (!s) return null; const x = s.querySelector('.status-close')?.getBoundingClientRect(); return { state: s.dataset.state, text: s.textContent, close: x ? [x.width, x.height] : null } })
const video_ = (p) => p.evaluate(() => document.querySelector('.editor video').currentTime)
/** The export sheet's line about the faces, the sheet closed again. */
const facesLine = async (p) => {
  await p.click('.export-bar .btn.primary')
  await p.waitForSelector('.export-sheet')
  const text = (await p.textContent('.export-faces')).trim()
  await p.click('.export-sheet .icon-btn')
  await p.waitForSelector('.export-sheet', { state: 'detached' })
  return text
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  const logs = []
  const ctx = await b.newContext({ viewport: { width: 360, height: 780 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL' })
  const p = await ctx.newPage()
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  const tune = url + (url.includes('?') ? '&' : '?') + 'detect=yunet:1,side:640,rate:1.5,reduced:1'
  /** Home again (once the editor has saved), then the one project opened. */
  const reopen = async (change) => {
    await p.waitForTimeout(2500)
    await p.goto(tune)
    await p.waitForSelector('.project', { timeout: 20000 })
    if (change) await p.evaluate(change.fn, change.arg)
    await p.click('.project-open')
    await p.waitForSelector('.editor .tabs', { timeout: 30000 })
    await p.waitForTimeout(800)
  }
  /** The saved project's blurs: [how] replaces the tracks or turns some off. */
  const edit = (how) => ({
    arg: how,
    fn: (how) => new Promise((resolve, reject) => indexedDB.databases().then((dbs) => {
      const r = indexedDB.open(dbs.find((x) => x.name.endsWith('-projects')).name)
      r.onerror = () => reject(r.error)
      r.onsuccess = () => {
        const t = r.result.transaction('state', 'readwrite'), st = t.objectStore('state')
        const keys = st.getAllKeys()
        keys.onsuccess = () => {
          const g = st.get(keys.result[0])
          g.onsuccess = () => {
            const s = g.result
            const blur = (id, first, cx) => { const boxes = new Float32Array(30 * 4); for (let k = 0; k < 30; k++) boxes.set([cx, 0.4, 0.2, 0.15], k * 4); return { id, first, boxes, best: first, person: id } }
            if (how === 'holes') { s.tracks = [blur(900, 0, 0.5), blur(901, 45, 0.5), blur(902, 90, 0.5)].map((x) => ({ ...x, person: 900 })); s.off = []; s.checkDone = false }
            if (how === 'alloff') s.off = s.tracks.map((x) => x.id)
            if (how === 'allon') { s.off = []; s.checkDone = true; s.seenHoles = [[27423]] }
            if (how === 'guess') {
              const run = (first, n, cx) => { const boxes = new Float32Array(n * 4); for (let k = 0; k < n; k++) boxes.set([cx, 0.5, 0.2, 0.15], k * 4); return { first, boxes } }
              s.tracks = [{ id: 920, ...run(0, 6, 0.2), best: 0, person: 920, guess: [run(6, 150, 0.7)] }]; s.off = []; s.look = { mode: 'solid', strength: 1, padding: 1.6 }
            }
            if (how === 'holesoff') { s.tracks = [blur(930, 0, 0.5), blur(930 + 1, 45, 0.5), blur(940, 0, 0.1)]; s.off = [940]; s.seenHoles = [] }
            // Two people lost a frame apart (the clip is 12 fps), one place (frames 12 and 13); 'pairfix' adds a blur by hand over the first one's hole.
            // 'same': both lost on frame 12.
            const span = (id, first, n, cx, person) => { const boxes = new Float32Array(n * 4); for (let k = 0; k < n; k++) boxes.set([cx, 0.4, 0.2, 0.15], k * 4); return { id, first, boxes, best: first, person } }
            if (how === 'pair' || how === 'same') { s.tracks = [span(950, 0, 12, 0.2, 950), span(951, 36, 12, 0.2, 950), span(952, 0, how === 'pair' ? 13 : 12, 0.8, 952), span(953, 48, 12, 0.8, 952)]; s.off = []; s.checkDone = false; s.seenHoles = [] }
            if (how === 'pairfix') s.tracks = [...s.tracks, { ...span(954, 10, 28, 0.2), manual: true }]
            if (how === 'oneoff') { s.tracks = [blur(910, 0, 0.3), blur(911, 0, 0.7)]; s.off = [911] }
            st.put(s, keys.result[0])
          }
        }
        t.oncomplete = () => { r.result.close(); resolve() }
        t.onerror = () => reject(t.error)
      }
    })),
  })
  try {
    await p.goto(tune)
    await p.waitForTimeout(800)
    await F.startBlur(p, video, { timeout: 600000 })
    await p.waitForTimeout(800)
    // ---- 1
    let s = await strip(p)
    // (On a phone the reduced notice's own line says it while its card is open: close the card, the strip's line is what is left.)
    for (let i = 0; i < 3 && await p.$('.dn-close'); i++) await p.click('.dn-close >> nth=0')
    await p.screenshot({ path: `${out}/notice-state.png` })
    await reopen()
    s = await strip(p)
    if (!s || s.state !== 'check' || !s.text.includes('הזיהוי חלקי')) fail('a reduced run: the strip says ' + JSON.stringify(s))
    if (!s.close || s.close[0] < 44 || s.close[1] < 44) fail('the close button: ' + JSON.stringify(s))
    await p.screenshot({ path: `${out}/1_partial.png` })
    await p.click('.status-close')
    await p.waitForTimeout(500)
    s = await strip(p)
    if (s && s.text.includes('הזיהוי חלקי')) fail('closed, and still there: ' + JSON.stringify(s))
    await reopen()
    s = await strip(p)
    if (s && s.text.includes('הזיהוי חלקי')) fail('closed before the reopen, back after it: ' + JSON.stringify(s))
    console.log('1: said once, closed with a 44 px button, stays closed after a reopen')
    // ---- 3 (before 2: the same project)
    await reopen(edit('holes'))
    s = await strip(p)
    if (s.state !== 'check' || !s.text.includes('ב-2 מקומות') || !s.close) fail('two holes: ' + JSON.stringify(s))
    await p.screenshot({ path: `${out}/2_holes.png` })
    let line = await facesLine(p)
    if (line !== 'טשטוש פעיל על פנים אחת · 2 מקומות לבדיקה') fail('the export line with two places not gone to: ' + line)
    const t0 = await video_(p)
    await p.click('.status-fix')
    await p.waitForTimeout(600)
    const t1 = await video_(p)
    s = await strip(p)
    if (!(t1 > t0 + 0.5) || s.state !== 'check' || !s.text.includes('במקום אחד')) fail(`the first place: ${t0} -> ${t1} ${JSON.stringify(s)}`)
    await p.click('.status-fix')
    await p.waitForTimeout(600)
    const t2 = await video_(p)
    s = await strip(p)
    if (!(t2 > t1 + 0.5) || (s && s.text.includes('מקומות'))) fail(`the last place: ${t1} -> ${t2} ${JSON.stringify(s)}`)
    await reopen()
    s = await strip(p)
    if (s && s.text.includes('ייתכן')) fail('gone through, back after a reopen: ' + JSON.stringify(s))
    line = await facesLine(p)
    if (line !== 'טשטוש פעיל על פנים אחת') fail('the export line after the places were gone to: ' + line)
    console.log('3: two places, each tap the next, done after the last, stays done')
    // ---- 3b: several holes in one place. "Check" marks only what it shows.
    const quiet = async (when) => { const x = await strip(p); if (x && x.text.includes('ייתכן')) fail(when + ': ' + JSON.stringify(x)) }
    const stillSaid = async (when) => { const x = await strip(p); if (!x || x.state !== 'check' || !x.text.includes('במקום אחד')) fail(when + ': ' + JSON.stringify(x)) }
    const check = async () => { await p.click('.status-fix'); await p.waitForTimeout(600); return video_(p) }
    await reopen(edit('pair'))
    await stillSaid('two holes, one place')
    const t3 = await check()
    await stillSaid('the second hole was not shown, and is not said')
    await reopen()
    await stillSaid('after a reopen, the second hole is not said')
    // The first hole fixed by a blur by hand, saved and reopened.
    await reopen(edit('pairfix'))
    await stillSaid('fixed and reopened, the other hole is not said')
    if (!(await check() > t3 + 0.05)) fail('check does not go to the other hole')
    await quiet('both gone to')
    await reopen()
    await quiet('both gone to, after a reopen')
    // Both lost on the same frame: shown together; one hole gone (its blur turned off, then undone), the other is said again.
    await reopen(edit('same'))
    await check()
    await quiet('both shown')
    await reopen()
    await quiet('both shown, nothing fixed, after a reopen')
    await F.openFaces(p)
    await p.click('.faces .face >> nth=0')
    await p.waitForTimeout(600)
    await stillSaid('one hole of the two gone, the other is not said')
    await p.click('.undo-btn')
    await p.waitForTimeout(600)
    await stillSaid('undone, the place is not said')
    console.log('3b: check marks only what it shows; a fix of one hole of a place brings the other back, also after a reopen')
    // ---- 4
    await reopen(edit('oneoff'))
    s = await strip(p)
    if (s.state !== 'check' || !s.text.includes('1 מתוך 2') || s.close) fail('one of two off: ' + JSON.stringify(s))
    await reopen(edit('alloff'))
    s = await strip(p)
    if (s.state !== 'blocked' || s.close) fail('all off: ' + JSON.stringify(s))
    console.log('4: "some are off" and "no blur is active" cannot be closed')
    await reopen(edit('holesoff'))
    s = await strip(p)
    if (s.state !== 'check' || !s.text.includes('ייתכן') || !s.close) fail('a hole beside a blur turned off: ' + JSON.stringify(s))
    console.log('4: a hole is said even with a blur turned off')
    // ---- 5
    await reopen(edit('guess'))
    s = await strip(p)
    if (!s || !s.text.includes('ייתכן')) fail('a stretch only guessed boxes cover is not said: ' + JSON.stringify(s))
    await p.evaluate(() => { window.__onitDraws = []; const v = document.querySelector('.editor video'); v.pause(); v.currentTime = 2 })
    await p.waitForFunction(() => window.__onitDraws.some((d) => Math.abs(d.t - 2) < 0.1 && d.faces === 1), null, { timeout: 20000 }).catch(() => fail('the preview does not draw a guessed box'))
    await p.screenshot({ path: `${out}/5_guess.png` })
    await p.click('.export-bar .btn.primary')
    await p.click('.export-go')
    await p.waitForSelector('.result video, .card.error', { timeout: 900000 })
    const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (err) fail('export: ' + err)
    const href = await p.getAttribute('a[download]', 'href')
    const bytes = await p.evaluate(async (h) => Array.from(new Uint8Array(await (await fetch(h)).arrayBuffer())), href)
    fs.writeFileSync(`${out}/out.mp4`, Buffer.from(bytes))
    /** The gray pixels of a small patch in the middle of the guessed box, 2 s in. */
    const patch = (f) => execFileSync('ffmpeg', ['-v', 'error', '-ss', '2', '-i', f, '-frames:v', '1', '-vf', 'crop=iw*0.08:ih*0.05:iw*0.66:ih*0.45,format=gray', '-f', 'rawvideo', '-'], { maxBuffer: 1e8 })
    const a = patch(video), c = patch(`${out}/out.mp4`)
    const mean = c.reduce((x, v) => x + v, 0) / c.length
    const spread = c.reduce((x, v) => x + Math.abs(v - mean), 0) / c.length
    const changed = c.reduce((x, v, k) => x + Math.abs(v - a[k]), 0) / c.length
    console.log('5: the export under the guessed box: spread', spread.toFixed(1), 'changed', changed.toFixed(1))
    if (!(spread < 6 && changed > 10)) fail('the export does not cover the guessed box')
    // ---- 2 (every blur on again, the notice still closed)
    await reopen(edit('allon'))
    s = await strip(p)
    if (s && /הזיהוי חלקי|ייתכן/.test(s.text)) fail('closed, and said again without a detection: ' + JSON.stringify(s))
    await F.openFaces(p)
    await p.click('.rerun-open')
    await p.waitForSelector('.rerun-sheet')
    await p.click('.rerun-run')
    await p.waitForSelector('.rerun-ask', { timeout: 10000 })
    await p.click('.opt-replace')
    await p.click('.rerun-ask-go')
    await p.waitForSelector('.rerun-progress', { timeout: 10000 })
    await p.waitForFunction(() => !document.querySelector('.rerun-progress'), null, { timeout: 600000 })
    await p.waitForTimeout(800)
    await reopen()
    s = await strip(p)
    if (!s || s.state !== 'check' || !/הזיהוי חלקי|ייתכן/.test(s.text) || !s.close) fail('after a new detection the notice is not back: ' + JSON.stringify(s))
    console.log('2: a new detection brings it back')
  } catch (e) {
    await p.screenshot({ path: `${out}/fail.png` }).catch(() => {})
    fs.writeFileSync(`${out}/log.txt`, logs.join('\n'))
    console.error('FAIL: ' + e.message)
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
