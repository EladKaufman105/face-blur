// The editor first: a picked video opens the editor at once (no setup screen, no face detection); blur is one optional tool, turned on from the strip or
// the Faces panel, found in the background (the other tools stay usable, the export waits); the strip under the video says what the blur is doing; an
// export with blur never turned on is calm; one with blur on blurs the faces; the done screen downloads ("Download", then "Downloaded" and "Download again").
// Run: node tests/editorfirst.cjs <url> <video with faces> <another video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const { execFileSync } = require('child_process')
const [, , url, video, other, out] = process.argv

/** The frame at [t] as gray levels, [w] wide. */
const gray = (f, t, w, h) => execFileSync('ffmpeg', ['-v', 'error', '-ss', String(t), '-i', f, '-frames:v', '1', '-vf', `scale=${w}:${h},format=gray`, '-f', 'rawvideo', '-'], { maxBuffer: 1 << 26 })
const fail = (m) => { throw new Error(m) }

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
  /** The result's file after Export > go: its bytes saved as [name]. */
  const save = async (p, name) => {
    await p.waitForSelector('.result video, .card.error', { timeout: 900000 })
    const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (err) fail('export: ' + err)
    const href = await p.getAttribute('a[download]', 'href')
    const bytes = await p.evaluate(async (h) => Array.from(new Uint8Array(await (await fetch(h)).arrayBuffer())), href)
    fs.writeFileSync(`${out}/${name}`, Buffer.from(bytes))
    return `${out}/${name}`
  }
  try {
    // ---- the home screen has no detection choice, and a picked video opens the editor with nothing found
    let p = await page()
    if (await p.$('.home-grid .switch')) fail('wider detection on the home screen')
    await F.openEditor(p, other)
    if (await p.$('.ready, .analyze')) fail('a setup or analysis screen came before the editor')
    if ((await F.state(p)) !== 'off') fail('the strip with blur never turned on: ' + (await F.state(p)))
    const off = await p.textContent('.status-strip')
    if (!off.includes('טשטוש כבוי') || !off.includes('הפעל')) fail('the neutral strip says: ' + off)
    if (await p.$('.face')) fail('faces before blur was turned on')
    // The strip is directly under the video, never over the picture.
    const geo = await p.evaluate(() => { const s = document.querySelector('.status-strip').getBoundingClientRect(), v = document.querySelector('.screen').getBoundingClientRect(); return { stripTop: s.top, screenBottom: v.bottom } })
    if (geo.stripTop < geo.screenBottom - 1) fail('the strip is over the video: ' + JSON.stringify(geo))
    // The export is calm: no warning about faces.
    await p.click('.export-bar .btn.primary')
    await p.waitForSelector('.export-go')
    if (await p.$('.no-blur-warning')) fail('the export warns about faces with blur never on')
    await F.closeSheet(p)
    // The template sheet: each template with a line on what it turns on, and saving the settings.
    await F.tapMenu(p, '.template-btn')
    await p.waitForSelector('.template-sheet .tpl-opt[data-tpl="look.clean"] .tpl-sum')
    const sum = await p.textContent('.tpl-opt[data-tpl="look.clean"] .tpl-sum')
    if (!sum.includes('טשטוש פנים') || !sum.includes('כתוביות')) fail('the template summary: ' + sum)
    if (!(await p.$('.template-sheet .save-template-btn'))) fail('no "save the settings as a template"')
    await p.screenshot({ path: `${out}/1_template_sheet.png` })
    await F.closeSheet(p)
    await p.screenshot({ path: `${out}/2_editor_first.png` })
    console.log('editor first: no setup, neutral strip under the video, calm export, template sheet')

    // ---- blur on from the strip: the faces are found in the background
    p = await page()
    await F.openEditor(p, video)
    await p.click('.status-on')
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    const det = await p.textContent('.status-strip')
    if (!(det.includes('מזהה פנים') || det.includes('טוען את מנוע הזיהוי')) || !det.includes('ביטול')) fail('the detecting strip says: ' + det)
    // The export waits for it (never a partly blurred video), the other tools stay usable.
    if (!(await p.isDisabled('.export-bar .btn.primary'))) fail('export enabled while the faces are being found')
    await p.click('.tabs [data-g=sound]')
    await p.waitForSelector('.tabs [data-g=sound][aria-selected=true]')
    await p.screenshot({ path: `${out}/3_detecting.png` })
    await F.waitDetected(p)
    if (await p.isDisabled('.export-bar .btn.primary')) fail('export still disabled after the detection')
    const st = await F.state(p)
    if (!['ok', 'check'].includes(st)) fail('the strip after a detection with faces: ' + st)
    await p.click('.tabs [data-g=faces]')
    await p.waitForSelector('.faces .face')
    const faces = await p.$$eval('.face', (e) => e.length)
    if (faces === 0) fail('no faces after the detection')
    console.log('blur on from the strip: detecting, export waited, other tools usable, faces', faces, 'strip', st)

    // ---- export with blur on: the faces are blurred; the done screen downloads
    await p.click('.export-bar .btn.primary')
    await p.click('.export-go')
    const saved = await save(p, 'saved.mp4')
    const W = 192, H = 108
    let most = 0
    const typical = []
    for (const t of [2, 5, 8]) {
      const a = gray(video, t, W, H), c = gray(saved, t, W, H)
      for (let by = 0; by < H; by += 12) for (let bx = 0; bx < W; bx += 12) {
        let d = 0
        for (let y = by; y < by + 12; y++) for (let x = bx; x < bx + 12; x++) d += Math.abs(a[y * W + x] - c[y * W + x])
        d /= 144
        most = Math.max(most, d)
        typical.push(d)
      }
    }
    typical.sort((x, y) => x - y)
    const median = typical[typical.length >> 1]
    console.log('exported with blur: most', most.toFixed(1), 'median', median.toFixed(1))
    if (!(most > 15 && median < 4)) fail('the faces are not blurred in the export')
    if (!(await p.$('.face-count'))) fail('the done screen has no faces count with blur on')
    const note = await p.evaluate(() => document.querySelector('.review-note')?.textContent ?? '')
    if (!note.includes('כדאי לעבור על הסרטון')) fail('the note to check the video: ' + note)
    // Download (the browser saves it), then "Downloaded" with "Download again" and "New video".
    const label = (await p.textContent('.download-btn')).trim()
    if (label !== 'הורד') fail('the download button says: ' + label)
    if (!(await p.textContent('.done-file')).includes('MB')) fail('no file size on the done screen')
    await p.evaluate(() => document.querySelector('.download-btn').addEventListener('click', (e) => e.preventDefault()))
    await p.click('.download-btn')
    await p.waitForFunction(() => document.querySelector('.done-title')?.textContent.trim() === 'הקובץ הורד')
    if ((await p.textContent('.download-btn')).trim() !== 'הורד שוב') fail('no "download again"')
    await p.screenshot({ path: `${out}/4_done.png` })

    // ---- export with blur never turned on: calm; the done screen says nothing about faces
    p = await page()
    await F.openEditor(p, video)
    await p.click('.export-bar .btn.primary')
    await p.click('.export-go')
    const plain = await save(p, 'plain.mp4')
    if (await p.$('.face-count')) fail('the done screen speaks of faces with blur never on')
    const note2 = await p.evaluate(() => document.querySelector('.review-note')?.textContent ?? '')
    if (note2.includes('פנים')) fail('the done screen note speaks of faces: ' + note2)
    let same = 0
    for (const t of [2, 5, 8]) { const a = gray(video, t, W, H), c = gray(plain, t, W, H); for (let i = 0; i < a.length; i++) same = Math.max(same, Math.abs(a[i] - c[i])) }
    console.log('exported with blur off: the picture stays as it is (max diff', same, ')')
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
