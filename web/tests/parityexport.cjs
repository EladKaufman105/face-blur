// The export's privacy gates and defaults, as the Android app has them: the "no active blur" warning in the
// export sheet, an export blocked while the people background has no masks, the app's defaults (quality
// "like the source", the .srt saved), and the HDR note (the web exports in SDR and says so, before and after).
// Run: node tests/parityexport.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const [, , url, video, out] = process.argv
const HE_NOBLUR = 'אין טשטוש פעיל: הפנים בסרטון לא יטושטשו.'
const HE_MASKS = 'הרקע של האנשים עדיין לא מוכן: קודם מזהים את האנשים בלשונית הרקע, או מכבים את הרקע.'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const hdrVideo = `${out}/hdr.mp4`
  // The same clip, tagged as HDR (PQ, BT.2020): the colour tags are what the web reads. The frames carry the tags too
  // (setparams): a newer ffmpeg (8) takes the source frames' own colours (SDR) over the output options.
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-t', '4', '-i', video, '-an', '-vf', 'setparams=color_primaries=bt2020:color_trc=smpte2084:colorspace=bt2020nc', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-color_primaries', 'bt2020', '-color_trc', 'smpte2084', '-colorspace', 'bt2020nc', '-x264-params', 'colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc', '-movflags', '+write_colr', hdrVideo])
  // What the clip's tags really are (shown if the HDR note doesn't come: the runner's ffmpeg may tag differently).
  const hdrTags = (() => { try { return execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'stream=color_transfer,color_primaries,color_space', '-of', 'compact', hdrVideo]).toString().trim() + ' | ' + execFileSync('ffmpeg', ['-version']).toString().split('\n')[0] } catch (e) { return 'ffprobe: ' + e.message } })()
  // And what the web's reader (mediabunny, the same library the app uses) makes of it.
  const hdrSeen = await (async () => { try { const m = await import('mediabunny'); const v = await new m.Input({ source: new m.BufferSource(fs.readFileSync(hdrVideo)), formats: m.ALL_FORMATS }).getPrimaryVideoTrack(); return JSON.stringify(await v.getColorSpace()) } catch (e) { return 'mediabunny: ' + e.message } })()
  console.log('hdr clip:', hdrTags, '| read as', hdrSeen)
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const logs = []
  const check = (ok, what) => { console.log(ok ? 'ok  ' : 'FAIL', what); if (!ok) throw new Error(what) }
  const open = async (file, init) => {
    const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL' })).newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    if (init) await p.addInitScript(init)
    await p.goto(url)
    await p.setInputFiles('.hero input[type=file]', file)
    await p.waitForSelector('.ready')
    await p.click('.blur-faces')
    await p.waitForSelector('.editor .tabs, .card.error', { timeout: 900000 })
    const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (err) throw new Error('analysis: ' + err)
    return p
  }
  const sheet = async (p) => { await p.click('.export-bar .btn.primary'); await p.waitForSelector('.export-sheet') }
  const closeSheet = async (p) => { await p.click('.export-sheet .icon-btn'); await p.waitForSelector('.export-sheet', { state: 'detached' }) }
  try {
    // An old saved choice (high quality, no .srt, from before the app's defaults) starts from the new defaults.
    const legacy = () => { try { localStorage.setItem(Object.keys(localStorage).find((k) => k.endsWith('.export')) ?? 'onit.export', JSON.stringify({ quality: 'high', srt: false, codec: 'avc', shortSide: 0, fps: 0 })) } catch {} }
    const p = await open(video, `(${legacy})()`)
    await p.click('.tabs button[data-g=faces]')
    const faces = await p.evaluate(() => document.querySelectorAll('.face').length)
    check(faces > 0, `faces found (${faces})`)

    // 1. The sheet: quality like the source, nothing to warn about while a blur is on.
    await sheet(p)
    const q = await p.evaluate(() => [...document.querySelectorAll('.export-sheet .seg button')].filter((e) => e.getAttribute('aria-checked') === 'true').map((e) => e.textContent.trim()))
    check(q.includes('כמו המקור') && !q.includes('גבוהה'), `quality defaults to like the source (${q.join(', ')})`)
    check((await p.locator('.no-blur-warning').count()) === 0, 'no warning while a blur is on')
    check((await p.locator('.hdr-note').count()) === 0, 'no HDR note for an SDR video')
    await closeSheet(p)

    // 2. Every blur off: the warning, in the app's words; not for the sound only.
    await p.click('.actions .btn:has-text("אף אחד")')
    await sheet(p)
    check((await p.textContent('.no-blur-warning')).trim() === HE_NOBLUR, 'warning shown when every blur is off')
    await p.screenshot({ path: `${out}/1_no_blur.png` })
    await p.click('.export-format button >> nth=1')
    check((await p.locator('.no-blur-warning').count()) === 0, 'no warning for MP3')
    await p.click('.export-format button >> nth=0')
    await closeSheet(p)
    await p.click('.actions .btn:has-text("הכל")')
    await sheet(p)
    check((await p.locator('.no-blur-warning').count()) === 0, 'warning gone when the blurs are back')
    await closeSheet(p)

    // 3. The people background with no masks: the export is blocked, with the app's message.
    await p.click('.tabs button[data-g=picture]')
    await p.click('.bg-key button >> nth=0')
    await p.click('.bg-fill button >> nth=1')
    await sheet(p)
    await p.click('.export-go')
    await p.waitForSelector('.toast', { timeout: 5000 })
    check((await p.textContent('.toast')).trim() === HE_MASKS, 'blocked, with the app\'s message')
    await p.waitForTimeout(1500)
    check((await p.locator('main.side.narrow, .result').count()) === 0 && (await p.locator('.editor').count()) === 1, 'no export started')
    await p.screenshot({ path: `${out}/2_blocked.png` })
    await p.click('.bg-fill button >> nth=0')
    await p.context().close()

    // 4. An HDR video: the note says it is exported in SDR; the done screen says so too, with the faces' count.
    const h = await open(hdrVideo)
    await sheet(h)
    await h.waitForSelector('.hdr-note', { timeout: 60000 }).catch(async (e) => { const sheetText = await h.evaluate(() => document.querySelector('.export-sheet')?.innerText.slice(0, 400)).catch(() => '?'); const workers = await h.evaluate(() => performance.getEntriesByType('resource').map((r) => r.name.split('/').pop()).filter((n) => /worker/.test(n)).join(',')).catch(() => '?'); throw new Error(`no HDR note (clip: ${hdrTags}, read as ${hdrSeen}; workers: ${workers}; probe logs: ${logs.filter((l) => /probe/.test(l)).join(' / ')}; sheet: ${sheetText}): ${e.message}`) })
    const note = (await h.textContent('.hdr-note')).trim()
    check(/SDR/.test(note) && /HDR/.test(note), `HDR note: ${note}`)
    await h.screenshot({ path: `${out}/3_hdr.png` })
    await h.click('.export-go')
    await h.waitForSelector('.result video, .card.error', { timeout: 900000 })
    const err = await h.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (err) throw new Error('export: ' + err)
    await h.waitForSelector('.hdr-done-note', { timeout: 10000 })
    check(true, 'the done screen says the video is in SDR')
    check(/\d+ (faces|פנים)|פנים אחת/.test(await h.textContent('.face-count')), `the done screen counts the faces (${(await h.textContent('.face-count')).trim()})`)
    await h.screenshot({ path: `${out}/4_done.png` })
    const saved = await h.evaluate(() => { const k = Object.keys(localStorage).find((k) => k.endsWith('.export')); return k ? JSON.parse(localStorage.getItem(k)) : null })
    check(saved && saved.quality === 'original' && saved.srt === true && saved.v === 2, `saved choices are the app's defaults (${JSON.stringify(saved)})`)
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
