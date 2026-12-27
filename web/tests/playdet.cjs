// The video plays as usual while the faces are being found, and the blur appears when the search is done. On a phone (touch), with a first detection running: Play is on, the
// time moves, and the picture is the video's own frame (paused, playing, after a seek far ahead, in full screen): nothing of the search is drawn on it. While it is, the label
// "faces aren't blurred yet" is on it, never absent: it goes only once a frame has been drawn with what was found. The export waits. A blur placed by hand meanwhile is kept.
// The video is playing when the search ends and goes on playing; from then on the faces are blurred, playing and paused, exactly as after a search with no playback.
// A stopped search takes the label away and the strip warns.
// Run: node tests/playdet.cjs <url> <video with faces> <another video with faces> <a third> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, v1, v2, v3, out] = process.argv
const fail = (m) => { throw new Error(m) }

/** In the page: gray levels of the picture on the canvas and of the video's own frame, and the label. */
const HELPERS = () => {
  const gray = (src, w, h) => {
    const c = document.createElement('canvas'); c.width = w; c.height = h
    const x = c.getContext('2d', { willReadFrequently: true })
    x.drawImage(src, 0, 0, w, h)
    const d = x.getImageData(0, 0, w, h).data
    const g = new Uint8Array(w * h)
    for (let i = 0; i < w * h; i++) g[i] = (d[i * 4] * 0.3 + d[i * 4 + 1] * 0.59 + d[i * 4 + 2] * 0.11) | 0
    return g
  }
  const label = () => {
    const e = document.querySelector('.screen .not-yet')
    if (!e) return null
    const r = e.getBoundingClientRect()
    return r.width > 20 && r.height > 10 && getComputedStyle(e).visibility === 'visible' && getComputedStyle(e).display !== 'none' ? e.textContent : null
  }
  window.__snap = (full) => {
    const v = document.querySelector('video'), c = document.querySelector('.view canvas')
    const W = 192, H = Math.round(W * c.height / c.width)
    const cv = gray(c, W, H), raw = gray(v, W, H)
    let d = 0
    for (let i = 0; i < W * H; i++) d += Math.abs(cv[i] - raw[i])
    return { ct: v.currentTime, diff: d / (W * H), label: label(), W, H, ...(full ? { cv: Array.from(cv), raw: Array.from(raw) } : {}) }
  }
  // Every screen frame: a moment with no label must come after a frame drawn with no search running (never an unblurred picture of a search without it).
  window.__watch = () => {
    window.__unlabelled = []
    let seen = false
    const f = () => {
      const l = label()
      if (l) seen = true
      const last = window.__onitDraws[window.__onitDraws.length - 1]
      if (seen && !l && (!last || last.searching)) window.__unlabelled.push({ t: document.querySelector('video').currentTime, last })
      requestAnimationFrame(f)
    }
    requestAnimationFrame(f)
  }
}
const mean = (a, b, idx) => { let d = 0; for (const i of idx) d += Math.abs(a[i] - b[i]); return d / Math.max(1, idx.length) }
const LABEL = 'הפנים עוד לא טושטשו · הטשטוש יופיע בסיום'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  // Three different clips one after the other (22 s, no repeated picture): what is at a time is never what was at another.
  const clip = `${out}/three.mp4`
  const fit = (n, l) => `[${n}:v]scale=768:432,fps=12,setsar=1[${l}]`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', v1, '-i', v2, '-i', v3, '-filter_complex', `${fit(0, 'a')};${fit(1, 'b')};${fit(2, 'c')};[a][b][c]concat=n=3:v=1:a=0`, '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-g', '12', '-an', clip])
  const b = await chromium.launch()
  const logs = []
  // The detection is pinned (as the other tests pin it: a result the same every run) and waits 70 ms a frame, so there is time to play, seek and look while it runs.
  const U = url + (url.includes('?') ? '&' : '?') + 'detect=side:640,rate:10,delay:70'
  const open = async (tune = '') => {
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL', colorScheme: 'dark' })
    await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
    await ctx.addInitScript(() => { window.__onitDraws = [] })
    const p = await ctx.newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(U + tune)
    await p.waitForTimeout(800)
    await F.openEditor(p, clip)
    await p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
    await p.evaluate(HELPERS)
    await p.evaluate(() => document.querySelector('video').pause())
    return p
  }
  const seek = async (p, t) => {
    await p.evaluate(async (t) => {
      const v = document.querySelector('video'); v.pause()
      await new Promise((r) => { v.addEventListener('seeked', r, { once: true }); v.currentTime = t })
    }, t)
    await p.waitForTimeout(350)
  }
  const snap = (p, full) => p.evaluate((f) => window.__snap(f), !!full)
  try {
    // ================= run A: with playback while the faces are searched for
    const p = await open()
    await p.screenshot({ path: `${out}/0_before.png` })
    await p.evaluate(() => window.__watch())
    await F.turnOn(p)
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    /** While the search runs: the label is there and the picture is the video's own frame. */
    const original = async (what) => {
      const s = await snap(p)
      if ((await F.state(p)) !== 'detecting') fail(`${what}: the detection ended before the check (the test needs a longer run)`)
      if (s.label !== LABEL) fail(`${what}: no label on the original picture: ` + JSON.stringify(s))
      if (s.diff > 3) fail(`${what}: the picture is not the video's own frame: ` + JSON.stringify(s))
      if ((await p.getAttribute('.export-bar .btn.primary', 'aria-disabled')) !== 'true') fail(`${what}: the export is not waiting for the detection`)
      return s
    }
    await p.waitForSelector('.screen .not-yet', { timeout: 5000 })
    await original('at the start')
    await p.screenshot({ path: `${out}/1_label.png` })
    if (await p.$('.play-hint')) fail('the old play lock hint is shown')
    if (await p.isDisabled('.transport .round')) fail('Play is off while the faces are searched for')
    // A blur placed by hand meanwhile.
    await F.openFaces(p)
    await p.click('.add-blur')
    const box = await p.locator('.screen canvas >> nth=0').boundingBox()
    await p.mouse.click(box.x + box.width * 0.06, box.y + box.height * 0.08)
    await p.waitForSelector('.tl-face.manual', { state: 'attached', timeout: 120000 })
    await seek(p, 0)
    await p.click('.transport .round')
    await p.waitForFunction(() => document.querySelector('video').currentTime > 1.5 && !document.querySelector('video').paused, null, { timeout: 15000 }).catch(async () => fail('the time does not move while the faces are searched for: ' + JSON.stringify(await p.evaluate(() => { const v = document.querySelector('video'); return [v.currentTime, v.paused, v.readyState] }))))
    if ((await F.state(p)) !== 'detecting') fail('the detection ended before it could be played over (the test needs a longer run)')
    if ((await p.evaluate(() => document.querySelector('video').disablePictureInPicture)) !== true) fail('the player can go to picture-in-picture')
    const playing = await snap(p)
    if (playing.label !== LABEL) fail('no label while playing: ' + JSON.stringify(playing))
    await p.screenshot({ path: `${out}/2_playing.png` })
    await p.evaluate(() => document.querySelector('video').pause())
    // Seeks far ahead and back: the original, labelled. (The hand blur is in a corner: it changes a few pixels, well under the bound.)
    for (const t of [19, 3, 8]) { await seek(p, t); await original(`after a seek to ${t} s`) }
    await p.click('.transport .fs-open')
    await p.waitForSelector('.screen.fs', { timeout: 5000 })
    await p.waitForTimeout(500)
    await original('in full screen')
    await p.screenshot({ path: `${out}/3_full.png` })
    await p.click('.fs-exit')
    await p.waitForSelector('.screen.fs', { state: 'detached', timeout: 5000 })
    await p.waitForTimeout(500)
    await original('back from full screen')
    // Playing (over and over) until the search ends: it goes on playing.
    await seek(p, 0)
    await p.click('.transport .round')
    const t0 = Date.now()
    while ((await F.state(p)) === 'detecting') {
      if (Date.now() - t0 > 600000) fail('the detection does not end')
      await p.evaluate(() => { const v = document.querySelector('video'); if (v.currentTime > 15) v.currentTime = 0 })
      await p.waitForTimeout(100)
    }
    await p.waitForTimeout(700)
    const st = await F.blurState(p)
    if (st === 'blocked' || st === 'off') fail('the detection did not finish: ' + st)
    if (await p.evaluate(() => document.querySelector('video').paused)) fail('the video stopped playing when the search ended')
    if (await p.$('.screen .not-yet')) fail('the label stays after the detection')
    const slipped = await p.evaluate(() => window.__unlabelled)
    if (slipped.length) fail('a picture of the search was on screen with no label: ' + JSON.stringify(slipped.slice(0, 3)))
    const draws = await p.evaluate(() => window.__onitDraws)
    if (!draws.some((d) => d.searching && d.faces === 0) && !draws.some((d) => d.searching)) fail('no draw of the search was logged')
    // (Each draw says how many blurs it has and how many of them were placed by hand. Until the search's faces are in, only those by hand; then more than those.)
    const early = draws.find((d) => d.searching && !d.got && d.faces > d.hand)
    if (early) fail('a draw of the search showed what it had found: ' + JSON.stringify(early))
    if (!draws.some((d) => (!d.searching || d.got) && d.faces > d.hand)) fail('no draw with the faces the search found (the blur by hand alone does not count)')
    await p.screenshot({ path: `${out}/4_done_playing.png` })
    await p.evaluate(() => document.querySelector('video').pause())
    if (!(await p.$('.tl-face.manual'))) fail('the blur placed by hand meanwhile is gone')
    // No picture was kept of what is under a blur placed during the search: its frame was bare.
    await F.openFaces(p)
    const hand = await p.$$eval('.faces .face', (els) => els.filter((e) => e.querySelector('.lbl')?.textContent === 'ידני').map((e) => !!e.querySelector('img')))
    if (hand.length !== 1) fail('the blur placed by hand is not in the list once: ' + JSON.stringify(hand))
    if (hand[0]) fail('a raw crop of the bare frame was kept for the blur placed during the search')
    if ((await p.getAttribute('.export-bar .btn.primary', 'aria-disabled')) === 'true') fail('the export stays blocked after the detection')
    const times = [1, 2, 3, 4, 5, 6]
    const finalA = {}
    for (const t of [...times, 8, 14]) { await seek(p, t); finalA[t] = await snap(p, true) }
    let withFace = 0
    for (const t of times) {
      const f = finalA[t]
      let n = 0
      // (Not the corner where the blur by hand was placed: it alone does not count.)
      for (let i = 0; i < f.W * f.H; i++) if (Math.abs(f.cv[i] - f.raw[i]) > 12 && !(i % f.W < f.W * 0.25 && Math.floor(i / f.W) < f.H * 0.3)) n++
      if (n >= 12) withFace++
    }
    if (withFace < 2) fail('too few frames with a blurred face after the search (' + withFace + ')')
    await p.screenshot({ path: `${out}/5_done.png` })
    console.log(`A: played and edited during the detection with the label, blurred at its end (${withFace} frames checked)`)
    await p.context().close()

    // ================= run B: the same detection with no playback at all: the same blur
    const q = await open()
    await F.turnOn(q)
    await q.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    await F.waitDetected(q)
    await q.waitForTimeout(600)
    for (const t of times) {
      await seek(q, t)
      const f = await snap(q, true)
      const a = finalA[t]
      // (Run A has the hand blur in its corner too: only where run B blurred is compared.)
      const R = []
      for (let i = 0; i < f.W * f.H; i++) if (Math.abs(f.cv[i] - f.raw[i]) > 12) R.push(i)
      if (mean(f.cv, a.cv, R) > 1.5) fail(`${t} s: the blur after a detection played over differs from one with no playback (mean step ${mean(f.cv, a.cv, R).toFixed(2)})`)
    }
    console.log('B: the blur after a detection played over is the blur of one with no playback')
    await q.context().close()

    // ================= run C: the search is stopped: no label, a warning
    const w = await open()
    await F.turnOn(w)
    await w.waitForSelector('.screen .not-yet', { timeout: 30000 })
    await w.click('.status-strip .status-cancel')
    await w.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state !== 'detecting', null, { timeout: 30000 })
    await w.waitForTimeout(500)
    if (await w.$('.screen .not-yet')) fail('the label stays after the detection was stopped')
    // (Never back to "off", which says nothing: blur was asked for and the faces are not blurred.)
    if ((await F.state(w)) !== 'blocked') fail('a stopped detection does not say the faces are not blurred: ' + (await F.blurState(w)) + ' / ' + (await F.state(w)))
    console.log(`C: stopped: no label, the strip says ${await F.state(w)}`)
    await w.context().close()
    console.log('playdet: ok')
  } catch (e) {
    console.log(logs.slice(-30).join('\n'))
    throw e
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
