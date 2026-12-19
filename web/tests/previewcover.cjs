// The preview keeps playing on a phone instead of showing the reload cover (Android Chrome, a 4K portrait clip, a slow decoder): the source video is a real, full-size
// element under the picture so the browser decodes and presents it (a 1 px transparent one has its frames dropped), and it is never seen; a frame that is gone for a
// moment (a seek, a slow 4K frame) leaves the blurred picture on the screen with a small pill, never the black cover; the cover is for a picture the faces or the eye
// changed under; a slow start, a page in the background and a paused picture are not stalls; a reload that makes no frame is tried again by itself.
// Run: node tests/previewcover.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }
// An Android phone: Chrome on Android 10, a touch screen, 2x pixels.
const UA = 'Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Mobile Safari/537.36'

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const portrait = `${out}/portrait.mp4`, k4 = `${out}/synthetic4k.mp4`, magenta = `${out}/magenta.mp4`
  // The clip with the faces (the video on a 720x1280 frame), a synthetic 4K portrait one (no faces, a moving pattern: a phone's 4K clip), and a flat magenta one (the raw picture that must never show).
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', video, '-t', '8', '-vf', 'scale=720:-2,pad=720:1280:0:(oh-ih)/2,fps=30', '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-an', portrait])
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc2=size=2160x3840:rate=30', '-t', '8', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '30', '-g', '30', '-pix_fmt', 'yuv420p', '-an', k4])
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'color=c=0xff00ff:size=720x1280:rate=30', '-t', '4', '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-an', magenta])
  const b = await chromium.launch()
  const logs = []
  // The hooks a test turns on from the page: the time frozen, the frame in the state of a slow decoder, the reload counted or swallowed, the page in the background.
  const HOOKS = () => {
    const d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'currentTime')
    Object.defineProperty(HTMLMediaElement.prototype, 'currentTime', { get() { return typeof window.__freeze === 'number' ? window.__freeze : d.get.call(this) }, set(v) { d.set.call(this, v) } })
    const rd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'readyState')
    Object.defineProperty(HTMLMediaElement.prototype, 'readyState', { get() { return typeof window.__rs === 'number' ? window.__rs : rd.get.call(this) } })
    const q = HTMLVideoElement.prototype.getVideoPlaybackQuality
    HTMLVideoElement.prototype.getVideoPlaybackQuality = function () { const r = q.call(this); if (typeof window.__freeze !== 'number') window.__fq = undefined
      else if (window.__fq === undefined) window.__fq = r.totalVideoFrames
      // A frozen player decodes nothing (only the frames a test says come, slowly).
      return { totalVideoFrames: (typeof window.__fq === 'number' ? window.__fq : r.totalVideoFrames) + (window.__fakeFrames || 0), droppedVideoFrames: r.droppedVideoFrames, corruptedVideoFrames: 0, creationTime: r.creationTime } }
    // The frame callbacks held back (a page in the background gets none): the callback is asked for again and not called while [window.__noVfc] is set.
    const rv = HTMLVideoElement.prototype.requestVideoFrameCallback
    HTMLVideoElement.prototype.requestVideoFrameCallback = function (cb) { const w = (n, m) => { if (window.__noVfc) rv.call(this, w); else cb(n, m) }; return rv.call(this, w) }
    window.__loads = 0
    const load = HTMLMediaElement.prototype.load
    // (The source video's own reloads only: a reload is a removeAttribute + load and a load again.)
    HTMLMediaElement.prototype.load = function () { if (this.parentElement && this.parentElement.classList.contains('screen')) window.__loads++; return load.call(this) }
    // The decoder that does not answer: the next [window.__dropSrc] sources set are swallowed (nothing loads, no event).
    const sd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src')
    Object.defineProperty(HTMLMediaElement.prototype, 'src', { get() { return sd.get.call(this) }, set(v) { if (window.__badSrc && v) { sd.set.call(this, 'data:video/mp4,x'); return } if (window.__dropSrc > 0 && v) { window.__dropSrc--; return } sd.set.call(this, v) } })
    // A page in the background.
    window.__hide = (h) => {
      Object.defineProperty(document, 'hidden', { configurable: true, get: () => h })
      Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => (h ? 'hidden' : 'visible') })
      document.dispatchEvent(new Event('visibilitychange'))
    }
  }
  let last = null
  const open = async (opts = {}) => {
    // One page at a time: a page of an older step would hold the CPU, and the browser calls the newer one hidden.
    if (last) await last.close().catch(() => {})
    const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL', userAgent: UA })
    const p = await ctx.newPage()
    last = ctx
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.addInitScript(HOOKS)
    if (opts.throttle) await (await ctx.newCDPSession(p)).send('Emulation.setCPUThrottlingRate', { rate: opts.throttle })
    await p.goto(url + (opts.fast ? '&detect=yunet:0,side:640,rate:5' : ''))
    await p.waitForTimeout(800)
    return p
  }
  const ink = (p, sel) => p.evaluate((s) => { const c = document.querySelector(s); const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let n = 0; for (let i = 3; i < d.length; i += 4) if (d[i] > 0) n++; return n }, sel)
  const shot = (p) => p.evaluate(() => document.querySelector('.view canvas').toDataURL())
  const ready = (p, t = 60000) => p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: t })
  /** Polls for [ms] and says whether [sel] was ever on the page. */
  const everSeen = (p, sel, ms) => p.evaluate(([s, t]) => new Promise((res) => { let seen = false; const i = setInterval(() => { if (document.querySelector(s)) seen = true }, 50); setTimeout(() => { clearInterval(i); res(seen) }, t) }), [sel, ms])
  const failed = []
  /** A step that fails is noted and the next one runs (the whole run fails at the end): one run shows everything that is wrong. */
  const step = async (name, f) => { if (process.env.ONLY && !process.env.ONLY.split(',').includes(name)) return; try { await f() } catch (e) { console.log('FAILED ' + name + ': ' + e.message); failed.push(name + ': ' + e.message) } }
  let p
  try {
    // ---- 1. a 4K clip on a throttled phone: the source video is decoded and presented (before: a 1 px transparent one, its frames dropped), and is a real element under the picture
    await step('1', async () => {
      p = await open({ throttle: 4 })
      await F.openEditor(p, k4)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => document.querySelector('video').play().catch(() => {}))
      await p.waitForTimeout(4000)
      const q = await p.evaluate(() => { const v = document.querySelector('.screen > video'), r = v.getBoundingClientRect(), w = document.querySelector('.view').getBoundingClientRect(), qq = v.getVideoPlaybackQuality(); return { total: qq.totalVideoFrames, dropped: qq.droppedVideoFrames, t: v.currentTime, paused: v.paused, vw: r.width, vh: r.height, inside: r.left >= w.left - 0.5 && r.top >= w.top - 0.5 && r.right <= w.right + 0.5 && r.bottom <= w.bottom + 0.5, wide: w.width } })
      console.log('4K on a throttled phone:', JSON.stringify(q))
      if (q.vw < 64 || q.vh < 64) fail('the source video is a speck (' + q.vw + 'x' + q.vh + '), the browser drops its frames')
      if (!q.inside) fail('the source video sticks out of the picture: ' + JSON.stringify(q))
      if (q.total < 10) fail('the 4K video decoded no frames: ' + JSON.stringify(q))
      if (q.dropped > q.total * 0.5) fail(`the browser dropped ${q.dropped} of ${q.total} frames of the source video: it is not presented`)
      if (await p.$('.preview-cover')) fail('the cover shows while a 4K video plays')
      if (await p.$('.preview-stalled')) fail('a 4K video that plays is called stalled')


    })
    // ---- 2. the raw video is never seen: not through a hidden picture, not at its edges, not when the blurred preview fails
    await step('2', async () => {
      p = await open()
      await F.openEditor(p, magenta)
      await ready(p)
      await p.waitForTimeout(800)
      const raw = async (label) => {
        const clip = await p.evaluate(() => { const r = document.querySelector('.view').getBoundingClientRect(); return { x: r.x, y: r.y, width: r.width, height: r.height } })
        const b64 = (await p.screenshot({ clip })).toString('base64')
        const n = await p.evaluate(async (s) => { const img = new Image(); img.src = 'data:image/png;base64,' + s; await img.decode(); const c = document.createElement('canvas'); c.width = img.width; c.height = img.height; const x = c.getContext('2d'); x.drawImage(img, 0, 0); const d = x.getImageData(0, 0, c.width, c.height).data; let m = 0; for (let i = 0; i < d.length; i += 4) if (d[i] > 150 && d[i + 2] > 150 && d[i + 1] < 90) m++; return m }, b64)
        return n
      }
      // The picture itself is the magenta (the clip has no faces: nothing is blurred): the count is the baseline.
      const base = await raw('picture')
      if (base < 1000) fail('the test clip is not on the screen: ' + base)
      // The canvases hidden altogether: only the screen's own black shows, never the source video under it.
      await p.addStyleTag({ content: '.view canvas { visibility: hidden !important; }' })
      await p.waitForTimeout(300)
      const hiddenRaw = await raw('canvases hidden')
      if (hiddenRaw > 0) fail(`the raw video shows under a hidden picture: ${hiddenRaw} px`)
      await p.evaluate(() => { const e = document.querySelector('.screen > video'); const r = e.getBoundingClientRect(), w = document.querySelector('.view').getBoundingClientRect(); window.__edge = [r.left - w.left, w.right - r.right, r.top - w.top, w.bottom - r.bottom] })
      const edge = await p.evaluate(() => window.__edge)
      if (edge.some((e) => e < 0)) fail('the source video reaches past the picture: ' + edge)
      console.log('raw video: never seen (hidden picture shows', hiddenRaw, 'px of it), margins', edge.map((e) => e.toFixed(1)).join(','))


    })
    // ---- 3. a frame gone for a moment while paused (a slow 4K seek, the decoder let go): the blurred picture stays, a small pill says it loads, never the black cover
    await step('3', async () => {
      p = await open({ fast: true })
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.click('.status-on')
      await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
      await F.waitDetected(p)
      if (!(await p.$('.blur-view'))) fail('the test clip has no faces found')
      await p.evaluate(async () => { const v = document.querySelector('video'); v.currentTime = 2; await new Promise((r) => v.addEventListener('seeked', r, { once: true })); v.pause() })
      await p.waitForTimeout(600)
      const blurred = await shot(p)
      await p.evaluate(() => { window.__rs = 1 })
      // A redraw that changes no faces (the guides): the frame is gone, the picture drawn with the same blur is still the right one.
      await p.click('.safe-toggle')
      const cover3 = await everSeen(p, '.preview-cover', 1500)
      if (cover3) fail('the black cover shows over a blurred picture while only the frame is gone')
      if (!(await p.$('.preview-loading'))) fail('no loading pill while the frame is gone')
      if ((await shot(p)) !== blurred) fail('the picture changed while the frame was gone')
      if (await p.$('.orig-badge')) fail('the original label with the blur view on')
      await p.screenshot({ path: `${out}/3_pill.png` })
      // The eye turned to the original while the frame is gone: the picture drawn may show what the eye now hides: covered (privacy first).
      await p.click('.blur-view')
      await p.waitForSelector('.preview-cover', { timeout: 5000 }).catch(() => fail('the eye changed under a gone frame and the picture is not covered'))
      if (await p.$('.preview-loading')) fail('the pill shows over the cover')
      await p.click('.blur-view')
      // The frame comes back by itself (no event, no tap): the picture is drawn again, the pill and the cover are gone.
      await p.evaluate(() => { window.__rs = undefined })
      await p.waitForFunction(() => !document.querySelector('.preview-cover') && !document.querySelector('.preview-loading'), null, { timeout: 8000 }).catch(() => fail('the pill or the cover stays after the frame is back'))
      console.log('a gone frame: the blurred picture stays with a pill; the eye under it covers; back by itself')


    })
    // ---- 4. a slow start is not a stall: the time stands still and the decoder works (frames come, slowly) for twice the wait: the video is not loaded again
    await step('4', async () => {
      p = await open()
      await F.openEditor(p, k4)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => { window.__onitStallMs = 2000; const v = document.querySelector('video'); v.loop = true; window.__freeze = v.currentTime; window.__rs = 1; window.__i = setInterval(() => { window.__fakeFrames = (window.__fakeFrames || 0) + 1 }, 700); v.play().catch(() => {}) })
      const sawStalled = await everSeen(p, '.preview-stalled, .preview-cover', 6500)
      const loads = await p.evaluate(() => window.__loads)
      if (loads > 0) fail(`a slow start was loaded again ${loads} time(s)`)
      if (sawStalled) fail('a slow start shows the stalled notice or the cover')
      await p.evaluate(() => { clearInterval(window.__i); window.__freeze = undefined; window.__rs = undefined })
      await p.waitForFunction(() => { const v = document.querySelector('video'); return !v.paused && v.currentTime > 0.3 }, null, { timeout: 15000 }).catch(() => fail('the video does not go on after a slow start'))
      console.log('slow start: not loaded again, not called stalled')


    })
    // ---- 5. a page in the background: the frames and the time stop, the page comes back: no reload, no notice
    await step('5', async () => {
      p = await open()
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => { window.__onitStallMs = 1200; const v = document.querySelector('video'); v.loop = true; return v.play().catch(() => {}) })
      await p.waitForFunction(() => document.querySelector('video').currentTime > 0.5, null, { timeout: 15000 })
      await p.evaluate(() => { window.__hide(true); window.__freeze = document.querySelector('video').currentTime })
      const bg = await everSeen(p, '.preview-stalled, .preview-cover', 4000)
      await p.evaluate(() => { window.__freeze = undefined; window.__hide(false) })
      await p.waitForTimeout(2500)
      const loads5 = await p.evaluate(() => window.__loads)
      if (loads5 > 0) fail(`the page in the background got the video loaded again ${loads5} time(s)`)
      if (bg || (await p.$('.preview-stalled')) || (await p.$('.preview-cover'))) fail('a notice or the cover after the page was in the background')
      console.log('background page: no reload, no notice')


    })
    // ---- 6. a reload that makes no frame (the decoder is held) is tried again by itself, with no tap, and the picture is never covered meanwhile
    await step('6', async () => {
      p = await open()
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => { window.__onitStallMs = 1200; window.__onitReloadMs = 1200; window.__onitBackoffMs = 300; const v = document.querySelector('video'); v.loop = true; v.play().catch(() => {}) })
      await p.waitForFunction(() => document.querySelector('video').currentTime > 0.5, null, { timeout: 15000 })
      // Frozen, and the first reload is swallowed (nothing loads, no event); the second one works.
      await p.evaluate(() => { window.__dropSrc = 1; window.__freeze = document.querySelector('video').currentTime; const v = document.querySelector('video'); const l = HTMLMediaElement.prototype.load; v.addEventListener('emptied', () => { window.__freeze = undefined }, { once: true }) })
      if (process.env.DBG) await p.evaluate(() => { const v = document.querySelector('video'); ['emptied','loadstart','loadedmetadata','seeking','seeked','pause','play','error'].forEach((n) => v.addEventListener(n, () => console.log('EV', n, performance.now() | 0, 'loads', window.__loads))) })
    const cover6 = await everSeen(p, '.preview-cover', 3500)
      await p.waitForFunction(() => { const v = document.querySelector('video'); return window.__loads >= 4 && window.__freeze === undefined && v.readyState >= 2 && !v.paused && v.currentTime > 0 }, null, { timeout: 20000 }).catch(async () => fail('no recovery by itself: ' + JSON.stringify(await p.evaluate(() => { const v = document.querySelector('video'); return [v.readyState, v.paused, v.currentTime, window.__loads, !!document.querySelector('.preview-stalled'), !!document.querySelector('.preview-cover')] }))))
      if (cover6) fail('the black cover showed while the video was being loaded again over a blurred picture')
      await p.waitForFunction(() => !document.querySelector('.preview-stalled') && !document.querySelector('.preview-cover') && !document.querySelector('.preview-loading'), null, { timeout: 8000 }).catch(() => fail('a notice stays after the video recovered'))
      const loads6 = await p.evaluate(() => window.__loads)
      if (loads6 < 4) fail('the reload was not tried again: ' + loads6 + ' loads')
      console.log('held decoder: tried again by itself (' + loads6 + ' loads), no cover')

    })
    // ---- 7. the tries go back to where the video was, not to 0:00 (a try that has not loaded has no time of its own; an older try's listener must not seek later)
    await step('7', async () => {
      p = await open()
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => { window.__onitStallMs = 1200; window.__onitReloadMs = 1000; window.__onitBackoffMs = 300; const v = document.querySelector('video'); v.loop = false; v.currentTime = 2; v.play().catch(() => {}) })
      await p.waitForFunction(() => document.querySelector('video').currentTime > 2.3, null, { timeout: 15000 })
      // Frozen at about 2.4 s; the first three reloads are swallowed (no loadedmetadata), the fourth loads.
      await p.evaluate(() => { window.__dropSrc = 3; window.__freeze = document.querySelector('video').currentTime; document.querySelector('video').addEventListener('emptied', () => { window.__freeze = undefined }, { once: true }) })
      await p.waitForFunction(() => window.__loads >= 8 && window.__freeze === undefined && document.querySelector('video').readyState >= 2, null, { timeout: 30000 }).catch(async () => fail('no recovery: ' + JSON.stringify(await p.evaluate(() => [window.__loads, document.querySelector('video').readyState, document.querySelector('video').currentTime]))))
      await p.waitForTimeout(1200)
      const t = await p.evaluate(() => document.querySelector('video').currentTime)
      if (t < 2.2) fail('the tries sent the video back to ' + t.toFixed(2) + ' s, not to about 2.4 s')
      console.log('tries keep the time:', t.toFixed(2))
    })

    // ---- 8. PRIVACY: a subtitle (and what the overlay holds) that changes while the frame is gone is drawn at once, and the kept picture is covered (it cannot be updated)
    await step('8', async () => {
      fs.writeFileSync(`${out}/a.srt`, '1\n00:00:00,000 --> 00:00:06,000\nשלום לכולם\n')
      p = await open()
      const chooser = p.waitForEvent('filechooser')
      await p.click('.tool >> nth=0')
      await (await chooser).setFiles(portrait)
      await p.waitForSelector('.editor .tabs', { timeout: 60000 })
      await ready(p)
      await p.evaluate(() => document.querySelector('video').pause())
      await p.waitForTimeout(600)
      const before = await ink(p, '.view canvas.layer:not(.rings)')
      await p.evaluate(() => { window.__rs = 1 })
      await p.setInputFiles('.srt-import input', `${out}/a.srt`)
      await p.waitForSelector('.cue-list .clip', { timeout: 10000 })
      await p.waitForTimeout(800)
      const after = await ink(p, '.view canvas.layer:not(.rings)')
      if (!(after > before)) fail(`the subtitle is not drawn while the frame is gone (${before} -> ${after})`)
      if (!(await p.$('.preview-cover'))) fail('the subtitles changed under a gone frame and the picture is not covered')
      console.log('subtitle under a gone frame: drawn, picture covered')
    })

    // ---- 9. PRIVACY: back from the background with a player that went on: no picture is drawn with the old time's blurs (the frame comes with the next callback)
    await step('9', async () => {
      p = await open({ fast: true })
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.click('.status-on')
      await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
      await F.waitDetected(p)
      await p.evaluate(() => { const v = document.querySelector('video'); v.loop = true; v.play().catch(() => {}) })
      await p.waitForTimeout(800)
      await p.evaluate(() => { window.__noVfc = true; window.__hide(true) })
      await p.waitForTimeout(2500)
      const same = await p.evaluate(() => { const c = document.querySelector('.view canvas'), a = c.toDataURL(); window.__hide(false); return a === c.toDataURL() })
      if (!same) fail('back from the background a frame was drawn with the blurs of the old time')
      await p.evaluate(() => { window.__noVfc = false })
      console.log('back from the background: nothing drawn at the old time')
    })

    // ---- 10. a tap on "Try again" after the tries ran out goes back to where the video was (a reset player says 0), and a seek made during the tries wins
    await step('10', async () => {
      p = await open()
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => { window.__onitStallMs = 1200; window.__onitReloadMs = 600; window.__onitBackoffMs = 200; const v = document.querySelector('video'); v.loop = false; v.currentTime = 2; v.play().catch(() => {}) })
      await p.waitForFunction(() => document.querySelector('video').currentTime > 2.3, null, { timeout: 15000 })
      await p.evaluate(() => { window.__badSrc = true; window.__freeze = document.querySelector('video').currentTime; document.querySelector('video').addEventListener('emptied', () => { window.__freeze = undefined }, { once: true }) })
      await p.waitForSelector('.preview-stalled', { timeout: 30000 }).catch(() => fail('the tries did not end with the notice'))
      await p.evaluate(() => { window.__badSrc = false })
      await p.click('.preview-stalled .btn')
      await p.waitForFunction(() => document.querySelector('video').readyState >= 2 && document.querySelector('video').currentTime > 0, null, { timeout: 20000 }).catch(() => fail('no recovery after the tap'))
      await p.waitForTimeout(800)
      const t = await p.evaluate(() => document.querySelector('video').currentTime)
      if (t < 2.2) fail('the tap sent the video back to ' + t.toFixed(2) + ' s, not to about 2.4 s')
      console.log('the tap keeps the time:', t.toFixed(2))
    })
    await step('11', async () => {
      p = await open()
      await F.openEditor(p, portrait)
      await ready(p)
      await p.waitForTimeout(500)
      await p.evaluate(() => { window.__onitStallMs = 1200; window.__onitReloadMs = 1500; window.__onitBackoffMs = 300; const v = document.querySelector('video'); v.loop = false; v.currentTime = 2; v.play().catch(() => {}) })
      await p.waitForFunction(() => document.querySelector('video').currentTime > 2.3, null, { timeout: 15000 })
      await p.evaluate(() => { window.__dropSrc = 3; window.__freeze = document.querySelector('video').currentTime; document.querySelector('video').addEventListener('emptied', () => { window.__freeze = undefined; document.querySelector('video').currentTime = 6 }, { once: true }) })
      await p.waitForFunction(() => window.__loads >= 8 && document.querySelector('video').readyState >= 2, null, { timeout: 30000 }).catch(() => fail('no recovery'))
      await p.waitForTimeout(800)
      const t = await p.evaluate(() => document.querySelector('video').currentTime)
      if (t < 5.5) fail('a seek to 6 s during the tries was overridden: the video is at ' + t.toFixed(2) + ' s')
      console.log('a seek during the tries wins:', t.toFixed(2))
    })

    if (failed.length) throw new Error(failed.length + ' step(s) failed:\n' + failed.join('\n'))
    console.log('previewcover: ok')
  } catch (e) {
    console.log(logs.slice(-15).join('\n'))
    throw e
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
