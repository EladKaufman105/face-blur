// No faces found, with the editor first: blur is never on by itself (a neutral strip and a calm export), and once it is turned on and finds nothing the strip
// says so and stays, the export warns, and a blur can be added by hand from the strip.
// Run: node tests/nofaces.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const { execFileSync } = require('child_process')
const [, , url, out] = process.argv

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const video = `${out}/bars.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=24:duration=3', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', video])
  const b = await chromium.launch()
  const logs = []
  try {
    const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL' })).newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url)
    await F.openEditor(p, video)
    // Blur was never turned on: the strip is neutral, and the export is calm (no warning about faces).
    if ((await F.state(p)) !== 'off') throw new Error('the strip with blur never turned on: ' + (await F.state(p)))
    await p.click('.export-bar .btn.primary')
    await p.waitForSelector('.export-go')
    if (await p.$('.no-blur-warning')) throw new Error('the export warns about faces although blur was never turned on')
    await p.keyboard.press('Escape')
    await p.waitForSelector('.export-go', { state: 'detached' })
    // Turned on, and no face found: the strip says so (and stays), the panel too, and the export warns.
    await F.runDetect(p)
    const strip = await p.textContent('.status-strip')
    if ((await F.state(p)) !== 'blocked' || !strip.includes('לא נמצאו פנים')) throw new Error('the strip after a detection with no faces: ' + strip)
    if (!(await p.textContent('.faces-card, .card:has(.rerun-open)').catch(() => '')).includes('לא נמצאו פנים בסרטון')) throw new Error('the Faces panel does not say no faces were found')
    await p.screenshot({ path: `${out}/1_no_faces.png` })
    await p.click('.export-bar .btn.primary')
    await p.waitForSelector('.no-blur-warning', { timeout: 5000 })
    await p.keyboard.press('Escape')
    await p.waitForSelector('.sheet-back', { state: 'detached', timeout: 5000 })
    // A wider detection from the panel: still none, and the strip stays.
    await p.click('.rerun-open')
    await p.click('.rerun-sheet .mode-extended')
    await p.click('.rerun-run')
    await F.waitDetected(p, 300000)
    if ((await F.state(p)) !== 'blocked') throw new Error('the strip after a thorough detection with no faces: ' + (await F.state(p)))
    // The strip's button: add a blur by hand.
    await p.click('.status-fix')
    await p.waitForSelector('.add-blur:has-text("ביטול")', { timeout: 5000 })
    console.log('no faces: the strip says so, the export warns, a blur is added by hand from the strip')
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
