// Detection that ran lighter than the app's is never silent: the editor (and the "no faces" screen)
// keep a notice for as long as the video is open, in Hebrew and in English; a full run has none.
// The reduced mode is forced with the page's ?detect=...,reduced:1 (a test's pace, the same code
// path as a device too slow for the full detection).
// Run: node tests/reduced.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const { execFileSync } = require('child_process')
const [, , url, video, out] = process.argv
const HE = 'המכשיר איטי, אז נבדקו פחות פריימים ובגודל קטן יותר. עברו על הסרטון ובדקו שכל הפנים מטושטשות.'
const EN = 'This device is slow, so fewer frames were checked, at a smaller size. Play the video and make sure every face is blurred.'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const bars = `${out}/bars.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=24:duration=2', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', bars])
  const bars720 = `${out}/bars720.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=1280x720:rate=24:duration=2', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', bars720])
  const b = await chromium.launch()
  const logs = []
  const fail = (m) => { throw new Error(m) }
  try {
    const open = async (locale, detect, file, selector, phone) => {
      const p = await (await b.newContext(phone ? { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale } : { viewport: { width: 1366, height: 860 }, locale })).newPage()
      p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      await p.goto(`${url}&detect=${detect}`)
      await F.startBlur(p, file, { timeout: 600000 })
      if (!(await p.$(selector))) throw new Error(`wanted ${selector}, got ` + (await p.evaluate(() => document.querySelector('main')?.className)))
      return p
    }
    const notice = (p) => p.evaluate(() => document.querySelector('.dn-card.detect-reduced .dn-text')?.textContent?.trim() ?? null)

    // A full run (the app's size, YuNet on, 15 a second; the clip is short and has no faces): no notice.
    let p = await open('he-IL', 'yunet:1,side:960', bars, '.status-strip.blocked')
    if ((await notice(p)) !== null) fail('a full detection shows the reduced notice')
    console.log('full: no notice')
    // A pinned tune weaker than the default (no YuNet, a smaller frame, fewer detections) is reduced too: the notice shows.
    for (const [weak, file] of [['yunet:0', bars], ['side:640', bars720], ['rate:2', bars]]) {
      p = await open('he-IL', weak, file, '.status-strip.blocked')
      if ((await notice(p)) !== HE) fail(`a weaker tune (${weak}) without the notice`)
    }
    console.log('weaker tunes: the notice')
    // A smaller frame that changes nothing for this video (640 px on a 640 x 360 clip) isn't weaker: no notice.
    p = await open('he-IL', 'side:640', bars, '.status-strip.blocked')
    if ((await notice(p)) !== null) fail('640 px on a 640 px video shows the reduced notice')
    console.log('a size that changes nothing: no notice')

    // A reduced detection that found faces: the strip says to check, and nothing was exported unasked (the editor is where it goes on).
    {
      const q = await open('he-IL', 'yunet:1,side:640,rate:1.5,reduced:1', video, '.status-strip.check')
      if ((await notice(q)) !== HE) fail('the editor after a reduced run has no notice')
      if (await q.$('.result, .live')) fail('a reduced detection went on to an export')
      await q.screenshot({ path: `${out}/0_check.png` })
      console.log('reduced: the strip says check, the editor has the notice, nothing exported')
    }

    // Reduced, Hebrew: the notice stays while the editor is used.
    p = await open('he-IL', 'yunet:1,side:640,rate:1.5,reduced:1', video, '.editor')
    if ((await notice(p)) !== HE) fail('Hebrew notice: ' + (await notice(p)))
    await p.click('.tabs button[data-g=sound]')
    await p.waitForTimeout(500)
    if ((await notice(p)) !== HE) fail('the notice went away with a tab')
    // The export sheet's footer says it too (a safety net for a closed card): open and closed.
    for (const closed of [false, true]) {
      if (closed) {
        await p.click('.dn-close')
        await p.waitForSelector('.dn-card.detect-reduced', { state: 'detached' })
        // Closed means closed: nothing of the caveat stays in the editor (no chip); only the export sheet says it, below.
        if (await p.$('.detect-chip, .alert-chip')) fail('a chip stays after the card was closed')
        if ((await notice(p)) !== null) fail('the card is still there after it was closed')
      }
      await p.click('.export-bar .btn.primary')
      await p.waitForSelector('.export-foot')
      const note = await p.$eval('.export-foot .export-detect-note', (e) => e.textContent).catch(() => null)
      if (!note || !note.includes(HE)) fail(`the export sheet does not repeat the reduced caveat (card ${closed ? 'closed' : 'open'}): ${note}`)
      await F.closeSheet(p)
    }
    await p.screenshot({ path: `${out}/1_reduced_he.png` })
    console.log('reduced he: closed with no chip, the export footer still says it')

    // English, on a phone: a line under the video, never over the picture (the page doesn't scroll).
    p = await open('en-US', 'yunet:1,side:640,rate:1.5,reduced:1', video, '.editor', true)
    if ((await notice(p)) !== EN) fail('English notice: ' + (await notice(p)))
    const m = await p.evaluate(() => {
      const n = document.querySelector('.dn-card.detect-reduced').getBoundingClientRect(), v = document.querySelector('.view').getBoundingClientRect()
      return { inside: n.top >= v.bottom - 1, h: n.height, w: n.width, vw: v.width, sideways: document.documentElement.scrollWidth > innerWidth, scrolls: document.documentElement.scrollHeight > document.documentElement.clientHeight + 0.5 }
    })
    if (!m.inside || m.sideways || m.scrolls) fail('the phone notice: ' + JSON.stringify(m))
    const cut = await F.cardCut(p, 'reduced')
    if (cut) fail('the reduced card is cut (en): ' + cut)
    const sc = await F.shortCard(p, 'reduced')
    if (sc) fail('the reduced card on a short screen: ' + sc)
    await p.screenshot({ path: `${out}/2_reduced_en_phone.png` })
    // Said once, with a title; the close button (48 px) closes it for good (no chip), and the export sheet's footer still says it.
    const card = await p.$eval('.dn-card.detect-reduced', (e) => ({ title: e.querySelector('.dn-title').textContent, close: (({ width, height }) => [width, height])(e.querySelector('.dn-close').getBoundingClientRect()), label: e.querySelector('.dn-close').getAttribute('aria-label'), text: e.textContent }))
    if (card.title !== 'Partial detection' || card.label !== 'Close' || card.close[0] < 47.5 || card.close[1] < 47.5 || card.text.split(EN).length !== 2) fail('the notice card: ' + JSON.stringify(card))
    await p.click('.dn-close')
    await p.waitForSelector('.dn-card.detect-reduced', { state: 'detached' })
    if (await p.$('.detect-chip, .alert-chip')) fail('a chip stays on the phone after the card was closed')
    await p.screenshot({ path: `${out}/2b_reduced_closed.png` })
    await p.click('.export-bar .btn.primary')
    await p.waitForSelector('.export-foot')
    const foot = await p.$eval('.export-foot .export-detect-note', (e) => e.textContent).catch(() => null)
    if (!foot || !foot.includes(EN)) fail('the export sheet (phone) does not say the reduced caveat after the card was closed: ' + foot)
    await F.closeSheet(p)
    console.log('reduced en (phone): closed, no chip, the export footer says it', JSON.stringify(m))

    // Hebrew, on a phone: the whole sentence (with what to do) is on the screen at 360x640 and 390x844.
    p = await open('he-IL', 'yunet:1,side:640,rate:1.5,reduced:1', video, '.editor', true)
    if ((await notice(p)) !== HE) fail('Hebrew phone notice: ' + (await notice(p)))
    const cutHe = await F.cardCut(p, 'reduced')
    if (cutHe) fail('the reduced card is cut (he): ' + cutHe)
    await p.setViewportSize({ width: 360, height: 640 })
    await p.waitForTimeout(400)
    await p.screenshot({ path: `${out}/4_reduced_he_360x640.png` })
    console.log('reduced he (phone): not cut')

    // No face found by a reduced detection: the screen says that too (a miss may be the lighter detection's).
    p = await open('he-IL', 'yunet:1,side:640,rate:1.5,reduced:1', bars, '.status-strip.blocked')
    if ((await notice(p)) !== HE) fail('no faces: the notice is missing')
    console.log('no faces reduced:', await notice(p))
    console.log('reduced: ok')
  } catch (e) {
    console.error('FAIL', e.message)
    console.error(logs.filter((l) => !/Failed to load|GL Driver/.test(l)).slice(-15).join('\n'))
    process.exitCode = 1
  } finally {
    await b.close()
  }
})()
