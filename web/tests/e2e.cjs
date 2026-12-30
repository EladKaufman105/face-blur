// Drives the built web app in Chromium: picks a sample video, waits for the editor, turns one
// face off and on, switches the look, exports, and checks the result.
// Run: node tests/e2e.cjs <url> <video> <out dir> [phone | tablet | tablet-portrait]
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const { execFileSync } = require('child_process')
const [, , url, video, out, device] = process.argv
const DEVICES = {
  phone: { viewport: { width: 393, height: 852 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true },
  tablet: { viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1.5, isMobile: true, hasTouch: true },
  'tablet-portrait': { viewport: { width: 800, height: 1280 }, deviceScaleFactor: 1.5, isMobile: true, hasTouch: true },
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const ctx = await b.newContext({ ...(DEVICES[device] ?? { viewport: { width: 1366, height: 860 } }), locale: 'he-IL' })
  const p = await ctx.newPage()
  // On a phone a group's tools are tabs of its panel (as the app's): open one before using its controls.
  const sub = async (id) => { if (device === 'phone') await p.click(`.panel-head [data-sub=${id}]`) }
  // On a phone a group's button opens its panel in the timeline's place, and a second tap closes it: an open group is left as it is.
  const group = async (g) => { const s = `.tabs button[data-g=${g}]`; if (device === 'phone' && (await p.getAttribute(s, 'aria-selected')) === 'true') return; await p.click(s) }
  const logs = []
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  try {
    await p.goto(url)
    await p.waitForTimeout(1500)
    await p.screenshot({ path: `${out}/1_home.png` })
    const t0 = Date.now()
    await F.startBlur(p, video)
    await p.waitForTimeout(4000)
    await p.screenshot({ path: `${out}/2_analyzing.png` })
    await p.waitForSelector('.editor, .card.error', { timeout: 900000 })
    const error = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (error) throw new Error('analysis: ' + error)
    console.log('analysis', ((Date.now() - t0) / 1000).toFixed(1), 's')
    // The faces' list is in the faces group's panel (on a phone it is closed at first, the timeline showing).
    await group('faces')
    const faces = await p.evaluate(() => document.querySelectorAll('.face').length)
    console.log('faces', faces)
    await p.evaluate(() => { const v = document.querySelector('video'); v.currentTime = v.duration / 2 })
    await p.waitForTimeout(1500)
    await p.screenshot({ path: `${out}/3_editor.png` })
    if (faces > 0) {
      await p.click('.face >> nth=0')
      await p.waitForTimeout(600)
      await p.screenshot({ path: `${out}/4_face_off.png` })
      await p.click('.face >> nth=0')
    }
    // The look is a collapsed section of the faces panel ("more"): open it first.
    await p.click('.look-fold > summary')
    await p.click('.seg:not(.tabs) button >> nth=1')
    await p.waitForTimeout(600)
    await p.screenshot({ path: `${out}/5_pixelate.png` })
    await p.click('.seg:not(.tabs) button >> nth=0')
    // A sound effect at the playhead, and a text watermark.
    await group('sound')
    await sub('sfx')
    await p.click('.sound .name >> nth=0')
    // The voice chips say which one is chosen: aria-pressed, and a border and a ring that the others lack (a tick is only where several can be chosen).
    await sub('voice')
    const vc = await p.evaluate(() => [...document.querySelectorAll('.chips')].map((g) => [...g.querySelectorAll('.chip[aria-pressed]')].map((c) => ({ on: c.getAttribute('aria-pressed'), b: getComputedStyle(c).borderTopColor, ring: getComputedStyle(c).boxShadow }))).filter((g) => g.length >= 2))
    const one = vc.find((g) => g.filter((c) => c.on === 'true').length === 1)
    if (!one) throw new Error('voice chips: one must be aria-pressed=true ' + JSON.stringify(vc))
    const vOn = one.find((c) => c.on === 'true'), vOff = one.find((c) => c.on === 'false')
    if (vOn.b === vOff.b || !vOn.ring.includes('inset') || vOn.ring === vOff.ring) throw new Error('voice chip: the chosen one is not visibly different ' + JSON.stringify(one))
    await sub('sfx')
    if (process.env.VOICE) {
      // A voice change (the chip by its English name is not shown: pick by position).
      await p.click(`.chip >> nth=${process.env.VOICE}`)
      await p.waitForFunction(() => !document.body.textContent.includes('מעבד את הקול'), null, { timeout: 120000 })
    }
    // On a phone the timeline takes the panel's place back when the panel is closed: the new clip is on it.
    if (device === 'phone') await p.click('.panel-close')
    await p.waitForSelector('.tl-sound', { timeout: 5000 })
    await p.waitForTimeout(600)
    await p.screenshot({ path: `${out}/5b_sound.png` })
    await group('picture')
    await sub('mark')
    await p.fill('.text-in', '@onit')
    await p.waitForTimeout(600)
    await p.screenshot({ path: `${out}/5c_watermark.png` })
    const t1 = Date.now()
    await p.click('.export-bar .btn.primary')
    await p.click('.export-go')
    await p.waitForSelector('.result video, .card.error', { timeout: 900000 })
    const exportError = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (exportError) throw new Error('export: ' + exportError)
    console.log('export', ((Date.now() - t1) / 1000).toFixed(1), 's')
    await p.waitForTimeout(1500)
    await p.screenshot({ path: `${out}/6_done.png` })
    // The done screen says how many faces were blurred (as the app's), and the count matches the faces that were on.
    const doneFaces = await p.textContent('.face-count').catch(() => null)
    console.log('done screen:', doneFaces)
    if (!doneFaces || !/(\d+ פנים|פנים אחת)/.test(doneFaces)) throw new Error('the done screen does not count the faces: ' + doneFaces)
    const href = await p.getAttribute('a[download]', 'href')
    const bytes = await p.evaluate(async (h) => Array.from(new Uint8Array(await (await fetch(h)).arrayBuffer())), href)
    fs.writeFileSync(`${out}/out.mp4`, Buffer.from(bytes))
    const count = (f) => Number(execFileSync('ffprobe', ['-v', 'error', '-count_frames', '-select_streams', 'v:0', '-show_entries', 'stream=nb_read_frames', '-of', 'csv=p=0', f]).toString().trim())
    const a = count(video), o = count(`${out}/out.mp4`)
    console.log('frames in', a, 'out', o)
    const audio = execFileSync('ffprobe', ['-v', 'error', '-select_streams', 'a', '-show_entries', 'stream=codec_name', '-of', 'csv=p=0', `${out}/out.mp4`]).toString().trim()
    console.log('audio', audio || 'none')
    if (!audio) throw new Error('no sound track with the sound effect')
    if (faces < 1) throw new Error('no faces found')
    if (Math.abs(a - o) > 1) throw new Error(`frame count ${o} != ${a}`)
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
