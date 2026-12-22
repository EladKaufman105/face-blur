// The video plays while the faces are being found, and never shows a face that is not blurred: on a phone (touch), with a first detection running, Play is on (no lock, no
// hint) and the time moves; the frames the detection has found (and that are older than the tracker's open tail) play blurred as the finished detection blurs them; every other
// frame is drawn under the soft cover (the whole frame strongly blurred and darkened) with the label "still finding faces here", never the frame itself: ahead of the detection, right after a seek ahead (the first frame
// after it, and while it plays on), and each draw's own time is checked against the boundary the page knew; the export waits as before; the detection ends with exactly
// the blur a run with no playback gives; the player has no picture-in-picture.
// Run: node tests/playdet.cjs <url> <video with faces> <another video with faces> <a third> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, v1, v2, v3, out] = process.argv
const fail = (m) => { throw new Error(m) }

/** In the page: gray levels of the picture on the canvas and of the video's own frame, and what they say (the page runs this in every sample). */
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
  // The mean step between neighbouring pixels: a picture with detail has some, a blurred one hardly any.
  const edge = (g, w, h) => { let s = 0, n = 0; for (let y = 0; y < h; y++) for (let x = 0; x < w - 1; x++) { s += Math.abs(g[y * w + x + 1] - g[y * w + x]); n++ } return s / n }
  // What the soft cover may show at most: the frame under a Gaussian of 5.5% of its long side (mirrored at the edges), a quarter of the way to the dark tone.
  const reference = (g, w, h) => {
    const s = 0.055 * Math.max(w, h), R = Math.ceil(3 * s)
    const k = Array.from({ length: 2 * R + 1 }, (_, i) => Math.exp(-((i - R) ** 2) / (2 * s * s))), sum = k.reduce((a, b) => a + b, 0)
    const mirror = (i, n) => { const m = ((i % (2 * n)) + 2 * n) % (2 * n); return m < n ? m : 2 * n - 1 - m }
    const pass = (src, dx, dy) => {
      const out = new Float64Array(w * h)
      for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) { let v = 0; for (let i = -R; i <= R; i++) v += k[i + R] * src[mirror(y + i * dy, h) * w + mirror(x + i * dx, w)]; out[y * w + x] = v / sum }
      return out
    }
    return Uint8Array.from(pass(pass(g, 1, 0), 0, 1), (v) => Math.round(0.75 * v + 0.25 * 18.4))
  }
  const spread = (g) => { const m = g.reduce((a, v) => a + v, 0) / g.length; return Math.sqrt(g.reduce((a, v) => a + (v - m) ** 2, 0) / g.length) }
  window.__snap = (full) => {
    const v = document.querySelector('video'), c = document.querySelector('.view canvas')
    const W = 192, H = Math.round(W * c.height / c.width)
    const cv = gray(c, W, H), raw = gray(v, W, H)
    let d = 0
    for (let i = 0; i < W * H; i++) d += Math.abs(cv[i] - raw[i])
    const covered = !!document.querySelector('.view[data-covered]')
    let soft = {}
    if (covered) {
      const ref = reference(raw, W, H)
      let dr = 0
      for (let i = 0; i < W * H; i++) dr += Math.abs(cv[i] - ref[i])
      // refE: the detail the reference has; refD: how far the picture is from it; spreads: how much the picture and the reference vary (a flat fill does not).
      soft = { refE: edge(ref, W, H), refD: dr / (W * H), cvS: spread(cv), refS: spread(ref) }
    }
    return { ct: v.currentTime, cvE: edge(cv, W, H), rawE: edge(raw, W, H), diff: d / (W * H), covered, ...soft, until: window.__onitUntil ?? null, W, H, ...(full ? { cv: Array.from(cv), raw: Array.from(raw) } : {}) }
  }
}
/** A raw frame shown: the canvas is the video's own frame (almost no difference, the detail of it kept), where the frame is past what the page knew was final. */
const leaks = (s) => s.diff < 5 && s.rawE > 1.5 && s.cvE > 0.6 * s.rawE
/** A covered picture that has more detail than the reference blur allows (rounding aside). */
const tooSharp = (s, slack = 0.35) => s.covered && !(s.cvE <= s.refE + slack)
/** A covered picture that is not the frame's soft cover: more detail than the reference, another picture (or flipped), or a flat fill. */
const notSoft = (s) => tooSharp(s) || !(s.refD < 10) || !(s.cvS >= 0.6 * s.refS)
const mean = (a, b, idx) => { let d = 0; for (const i of idx) d += Math.abs(a[i] - b[i]); return d / Math.max(1, idx.length) }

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
    await p.click('.status-on')
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    // From the first moment the picture is covered (no face is found yet), and says so.
    await p.waitForSelector('.view[data-covered] ~ *, .view[data-covered]', { timeout: 5000 })
    const first = await snap(p)
    if (!first.covered || first.cvE > 0.4 * first.rawE || notSoft(first)) fail('the picture is not covered before the first faces are found: ' + JSON.stringify(first))
    if (!(await p.$('.preview-searching'))) fail('no label on the covered picture')
    await p.screenshot({ path: `${out}/1_covered_label.png` })
    // Play is on (a phone too), with no lock and no hint, and the sound and the time run.
    if (await p.$('.play-hint')) fail('the old play lock hint is shown')
    if (await p.isDisabled('.transport .round')) fail('Play is off while the faces are searched for')
    if ((await p.getAttribute('.transport .round', 'class')).includes('locked')) fail('the play button looks locked')
    if ((await p.getAttribute('.export-bar .btn.primary', 'aria-disabled')) !== 'true') fail('the export is not waiting for the detection')
    await p.waitForFunction(() => window.__onitUntil > 3, null, { timeout: 90000 })
    await seek(p, 0)
    await p.click('.transport .round')
    await p.waitForFunction(() => document.querySelector('video').currentTime > 1.5 && !document.querySelector('video').paused, null, { timeout: 15000 }).catch(async () => fail('the time does not move while the faces are searched for: ' + JSON.stringify(await p.evaluate(() => { const v = document.querySelector('video'); return [v.currentTime, v.paused, v.readyState] }))))
    if ((await F.state(p)) !== 'detecting') fail('the detection ended before it could be played over (the test needs a longer run)')
    const pd = await p.evaluate(() => document.querySelector('video').disablePictureInPicture)
    if (pd !== true) fail('the player can go to picture-in-picture')
    // The picture plays on: blurred where the faces are found, covered where they are not. A screenshot of each.
    await p.waitForTimeout(600)
    const playing = await snap(p)
    await p.screenshot({ path: `${out}/2_playing.png` })
    // Pause, and wait until the detection has gone well on, then the frames it found, one by one (each is drawn blurred by the faces so far).
    await p.evaluate(() => document.querySelector('video').pause())
    await p.waitForFunction(() => window.__onitUntil > 7.5, null, { timeout: 120000 })
    const times = [1, 2, 3, 4, 5, 6]
    const prov = {}
    for (const t of times) {
      await seek(p, t)
      const s = await snap(p, true)
      if (s.covered) fail(`${t} s is found and still covered: ` + JSON.stringify({ ...s, cv: 0, raw: 0 }))
      prov[t] = s
    }
    await p.screenshot({ path: `${out}/3_found_blurred.png` })
    // A seek ahead of the detection (into the third clip: 18 s on): covered at once, the first frame after the seek and every one after, never the frame itself.
    if ((await F.state(p)) !== 'detecting') fail('the detection ended before the seek ahead (the test needs a longer run)')
    const until0 = await p.evaluate(() => window.__onitUntil)
    if (until0 > 17) fail('the detection is nearly at the end (until ' + until0 + ' s): the seek ahead would not be ahead')
    const samples = await p.evaluate(async () => {
      const v = document.querySelector('video')
      const out = []
      const take = (tag) => out.push({ tag, ...window.__snap(false), seeking: v.seeking, rs: v.readyState })
      for (const ev of ['seeking', 'seeked', 'loadeddata', 'canplay', 'timeupdate', 'playing']) v.addEventListener(ev, () => take(ev))
      take('before')
      v.currentTime = 19
      take('set')
      const t0 = performance.now()
      await new Promise((res) => { const f = () => { take('raf'); performance.now() - t0 < 1800 ? requestAnimationFrame(f) : res() }; f() })
      // On, from there (the sound plays, the time moves), still ahead of the detection.
      await v.play().catch(() => {})
      const t1 = performance.now()
      await new Promise((res) => { const f = () => { take('play-raf'); performance.now() - t1 < 1500 ? requestAnimationFrame(f) : res() }; f() })
      v.pause()
      return out
    })
    await p.screenshot({ path: `${out}/3b_covered_ahead.png` })
    const after = samples.filter((s) => s.tag !== 'before')
    // (A sample while the player is still seeking is of the player's old frame in both the canvas and the video: the picture on the canvas then is the last one drawn, which the draw log below judges.)
    const ahead = after.filter((s) => s.ct > (s.until ?? 0) + 0.5 && !s.seeking && s.rs >= 2)
    if (ahead.length < 10) fail('too few samples ahead of the detection: ' + ahead.length)
    const raw = ahead.filter(leaks)
    if (raw.length) fail('a raw frame is shown ahead of the detection: ' + JSON.stringify(raw[0]))
    const sharp = ahead.filter((s) => tooSharp(s, 0.6))
    if (sharp.length) fail('a covered frame shows more detail than the soft cover may: ' + JSON.stringify(sharp[0]))
    const seeked = ahead.filter((s) => s.tag === 'seeked' || s.tag === 'raf' || s.tag === 'play-raf').filter((s) => !s.seeking && s.rs >= 2 && Math.abs(s.ct - 19) < 3)
    if (!seeked.length || !seeked.every((s) => s.covered && s.cvE < 0.4 * s.rawE)) fail('the frames after a seek ahead are not all covered: ' + JSON.stringify(seeked.filter((s) => !(s.covered && s.cvE < 0.4 * s.rawE)).slice(0, 2)))
    const moved = Math.max(...after.map((s) => s.ct))
    if (moved < 20) fail('the time did not move on over the covered part: ' + moved)
    // The draw log: every picture drawn while the detection ran was either covered or older than the boundary the page knew, by its own time and the player's.
    const draws = await p.evaluate(() => window.__onitDraws.filter((d) => d.guard))
    if (draws.length < 20) fail('few draws logged: ' + draws.length)
    const bad = draws.filter((d) => !d.cover && !(d.until !== null && Math.max(d.t, d.ct) <= d.until))
    if (bad.length) fail('a frame was drawn that is not final: ' + JSON.stringify(bad[0]))
    if (!draws.some((d) => d.cover) || !draws.some((d) => !d.cover)) fail('the log lacks covered or shown frames')
    console.log(`A: played during the detection (at ${playing.ct.toFixed(1)} s, covered or blurred as it went), ${draws.length} draws all covered or final, ${ahead.length} samples ahead of the boundary with no raw frame`)
    // Back to a found frame: shown again, blurred (not left covered).
    await seek(p, 3)
    const back = await snap(p)
    if (back.covered) fail('a found frame stays covered after going back to it')
    await p.screenshot({ path: `${out}/4_back_found.png` })
    if ((await p.getAttribute('.export-bar .btn.primary', 'aria-disabled')) !== 'true') fail('the export is not waiting for the detection (still running)')
    // The detection ends: no label, nothing covered, the export is allowed.
    await F.waitDetected(p)
    const st = await F.state(p)
    if (st === 'blocked' || st === 'off') fail('the detection did not finish: ' + st)
    await p.waitForTimeout(600)
    if (await p.$('.preview-searching')) fail('the label stays after the detection')
    if (await p.$('.view[data-covered]')) fail('the picture stays covered after the detection')
    if ((await p.getAttribute('.export-bar .btn.primary', 'aria-disabled')) === 'true') fail('the export stays blocked after the detection')
    await p.screenshot({ path: `${out}/5_done.png` })
    const finalA = {}
    for (const t of [...times, 8, 14]) { await seek(p, t); finalA[t] = await snap(p, true) }
    // The blur drawn from the faces found so far is the one the finished detection gives (the same region, hidden alike).
    let withFace = 0
    for (const t of times) {
      const f = finalA[t], pr = prov[t]
      const R = []
      for (let i = 0; i < f.W * f.H; i++) if (Math.abs(f.cv[i] - f.raw[i]) > 12) R.push(i)
      if (R.length < 12) continue
      withFace++
      // Blurred in the finished picture (it differs from the frame there), and the provisional picture is the same there and everywhere.
      const inR = mean(pr.cv, pr.raw, R)
      if (inR < 4) fail(`${t} s: the face is not blurred in the picture drawn during the detection (${inR.toFixed(1)} from the frame; ${R.length} px)`)
      // One-sided, per pixel: where the finished picture is blurred (it differs from the frame), the picture drawn during the detection differs from the frame at least half as much,
      // on 90% of the pixels (the edge of an ellipse is feathered). More blur is allowed (a crowded frame is merged into bigger shapes); less blur, an offset blur or the wrong frame is not.
      let ok = 0
      for (const i of R) if (Math.abs(pr.cv[i] - pr.raw[i]) >= 0.5 * Math.abs(f.cv[i] - f.raw[i])) ok++
      console.log(`   ${t} s: ${(100 * ok / R.length).toFixed(0)}% of ${R.length} px blurred as much`)
      if (ok < 0.9 * R.length) fail(`${t} s: the blur drawn during the detection is not at least the finished one (${(100 * ok / R.length).toFixed(0)}% of ${R.length} px as blurred)`)
    }
    if (withFace < 2) fail('the clip shows too few faces to judge the blur (' + withFace + ')')
    console.log(`A: ${withFace} found frames drawn during the detection equal the finished detection's`)
    await p.context().close()

    // ================= run B: the same detection with no playback at all: the same blur
    const q = await open()
    await q.click('.status-on')
    await q.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    await F.waitDetected(q)
    await q.waitForTimeout(600)
    for (const t of [...times, 8, 14]) {
      await seek(q, t)
      const f = await snap(q, true)
      const a = finalA[t]
      const all = mean(f.cv, a.cv, Array.from({ length: f.W * f.H }, (_, i) => i))
      if (all > 1.5) fail(`${t} s: the blur after a detection played over differs from one with no playback (mean step ${all.toFixed(2)})`)
    }
    console.log('B: the blur after a detection played over is the blur of one with no playback')
    await q.context().close()
    // ================= run C: the container's frame rate is not known (the packet list failed or took too long): no frame is ever shown before the detection ends
    const w = await open(',nofps:1')
    await w.click('.status-on')
    await w.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    await w.evaluate(() => { window.__onitDraws.length = 0 })
    await seek(w, 0)
    await w.click('.transport .round')
    await w.waitForTimeout(4000)
    for (const t of [0.5, 2, 5]) { await seek(w, t); const s = await snap(w); if (!s.covered || s.cvE > 0.4 * s.rawE || notSoft(s)) fail('without the frame rate the picture at ' + t + ' s is not covered: ' + JSON.stringify({ ...s, cv: 0, raw: 0 })) }
    if (await w.evaluate(() => window.__onitUntil !== undefined)) fail('a preview was made without the frame rate')
    if ((await F.state(w)) !== 'detecting') fail('the detection ended before the check (the test needs a longer run)')
    const shown = await w.evaluate(() => window.__onitDraws.filter((d) => d.guard && !d.cover).length)
    if (shown) fail('a frame was shown without the frame rate: ' + shown)
    await F.waitDetected(w)
    await w.waitForTimeout(600)
    if (await w.$('.view[data-covered]')) fail('the picture stays covered after the detection (no frame rate)')
    console.log('C: without the container frame rate every frame stays covered to the end')
    await w.context().close()
    console.log('playdet: ok')
  } catch (e) {
    console.log(logs.slice(-30).join('\n'))
    throw e
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
