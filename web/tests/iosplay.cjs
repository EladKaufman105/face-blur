// The preview plays smoothly on a phone (an iPhone's Safari: a device pixel ratio of 3, a slow CPU, a 1080p 30 fps clip with faces, blurred):
//  - the picture's canvases are drawn at the size the picture fills on the screen, at most 2 px for each CSS pixel (not 3x: an iPhone's screen), never more than 1280;
//  - over seconds of playback with the CPU throttled the media clock keeps up with the wall clock;
//  - the editor's root is not rendered for every frame (the clock, the lists and the panels hear the time ten times a second; the picture and the
//    timeline's playhead follow each frame without a render);
//  - the picture goes on being drawn for every frame, blurred (previewcover.cjs, playback.cjs and privacy.cjs test that it is never unblurred).
// Run: node tests/iosplay.cjs <url> <video with faces> <out dir>      (env: THROTTLE=4 SECS=5 MINRATE=0.9 REPORT=1 URL2=<another build to compare>)
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, video, out] = process.argv
const THROTTLE = Number(process.env.THROTTLE || 4), SECS = Number(process.env.SECS || 5), MINRATE = Number(process.env.MINRATE || 0.9)
const fail = (m) => { throw new Error(m) }

async function run(b, logs, name, w, h) {
  const clip = `${out}/${name}.mp4`
  // The walking clip, scaled, 20 s long at 30 fps.
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-stream_loop', '2', '-i', video, '-t', '20', '-vf', `scale=${w}:${h},fps=30`, '-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '23', '-pix_fmt', 'yuv420p', '-an', clip])
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 3, isMobile: true, hasTouch: true, locale: 'he-IL' })
  const p = await ctx.newPage()
  p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  await p.addInitScript(() => {
    window.__long = []
    try { new PerformanceObserver((l) => { for (const e of l.getEntries()) window.__long.push(e.duration) }).observe({ entryTypes: ['longtask'] }) } catch {}
  })
  await p.goto(url + '&detect=yunet:0,side:640,rate:5')
  await p.waitForTimeout(800)
  await F.openEditor(p, clip)
  await p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: 60000 })
  await F.runDetect(p, { mode: 'fast' })
  if ((await F.state(p)) === 'blocked') fail('the detection was blocked')
  await p.click('.top-more')
  if (!(await p.$('.top-menu .blur-view'))) fail('no faces found in the test clip')
  await p.keyboard.press('Escape')
  // A phone is paused while the faces are found; the person presses Play after.
  await p.evaluate(() => { const v = document.querySelector('video'); v.pause(); v.currentTime = 0 })
  await p.waitForTimeout(600)
  const cdp = await ctx.newCDPSession(p)
  await cdp.send('Emulation.setCPUThrottlingRate', { rate: THROTTLE })
  await p.evaluate(() => { window.__long.length = 0; window.__onitRenderCount = 0; window.__onitDrawCount = 0 })
  await p.click('.transport .round')
  await p.waitForFunction(() => !document.querySelector('video').paused, null, { timeout: 10000 })
  const r = await p.evaluate((secs) => new Promise((res) => {
    const v = document.querySelector('video')
    const t0 = v.currentTime, w0 = performance.now(), q0 = v.getVideoPlaybackQuality().totalVideoFrames
    setTimeout(() => {
      const wall = (performance.now() - w0) / 1000
      const layers = [...document.querySelectorAll('.view canvas')].map((x) => [x.width, x.height])
      res({ media: v.currentTime - t0, wall, decoded: v.getVideoPlaybackQuality().totalVideoFrames - q0, renders: window.__onitRenderCount, draws: window.__onitDrawCount, long: window.__long.slice(), layers, paused: v.paused, stalled: !!document.querySelector('.preview-stalled'), cover: !!document.querySelector('.preview-cover') })
    }, secs * 1000)
  }), SECS)
  await ctx.close()
  const longSum = r.long.reduce((a, x) => a + x, 0)
  return { ...r, rep: { clip: `${w}x${h}`, rate: +(r.media / r.wall).toFixed(2), drawsPerSec: +(r.draws / r.wall).toFixed(1), rendersPerSec: +(r.renders / r.wall).toFixed(1), rendersPerDraw: +(r.renders / Math.max(1, r.draws)).toFixed(2), decodedPerSec: +(r.decoded / r.wall).toFixed(1), longTasks: r.long.length, longMs: Math.round(longSum), longMax: Math.round(Math.max(0, ...r.long)), canvas: r.layers[0].join('x'), layers: r.layers.map((l) => l.join('x')).join(' ') } }
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const logs = []
  try {
    const sizes = process.env.SIZES ? process.env.SIZES.split(',').map((s) => s.split('x').map(Number)) : [[1920, 1080], [640, 360]]
    const reps = []
    for (const [w, h] of sizes) {
      const r = await run(b, logs, `clip${w}`, w, h)
      console.log(`throttle ${THROTTLE}x, DPR 3:`, JSON.stringify(r.rep))
      reps.push(r.rep)
      if (process.env.REPORT) continue
      if (r.paused || r.stalled || r.cover) fail('the preview stopped or was covered while playing: ' + JSON.stringify({ paused: r.paused, stalled: r.stalled, cover: r.cover }))
      const rate = r.media / r.wall
      if (rate < MINRATE) fail(`the media clock ran at ${rate.toFixed(2)}x of real time (needs ${MINRATE}x)`)
      // The canvases: the box on a 390 px phone is 390 CSS px wide (a 16:9 clip): at most 2 px each, in steps of 160 -> 800, never the 3x screen's 1170 (nor the old 1280).
      const big = Math.max(...r.layers.flat())
      if (big > 800) fail('a picture canvas is larger than 2 px for each CSS pixel of the picture: ' + JSON.stringify(r.layers))
      if (new Set(r.layers.map((l) => l.join('x'))).size !== 1) fail('the picture and its layers differ in size: ' + JSON.stringify(r.layers))
      // The editor tells its state the time at most ten times a second (+ the play/pause and seeks around it).
      if (r.renders / r.wall > 14) fail(`the editor renders ${(r.renders / r.wall).toFixed(1)} times a second while playing (a frame must not render the editor's root)`)
      if (r.draws < 1) fail('nothing was drawn while playing')
    }
    fs.writeFileSync(`${out}/report.json`, JSON.stringify(reps))
    if (!process.env.REPORT) console.log('iosplay: ok')
  } catch (e) {
    console.log(logs.slice(-15).join('\n'))
    throw e
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
