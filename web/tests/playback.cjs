// The preview never freezes silently and never shows an unblurred face: with the player frozen (its frame callbacks gone and its time standing still, as a
// 4K clip on a phone whose decoder is busy), the eye, the safe-zone guides and the finished detection still redraw the picture; the player is paused and says so
// (the transport never shows "playing" over a frozen picture); with "original" on a label says so; when the blurred preview cannot be drawn (no WebGL, a lost
// context) the picture is covered and says so, never the raw video; a 4K frame is drawn at no more than 1280 px.
// Run: node tests/playback.cjs <url> <video with faces> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  // A portrait clip with the faces (the video on a 720x1280 frame) and a 4K one (a few seconds, no detection).
  const portrait = `${out}/portrait.mp4`, k4 = `${out}/portrait4k.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', video, '-t', '8', '-vf', 'scale=720:-2,pad=720:1280:0:(oh-ih)/2,fps=30', '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-an', portrait])
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', video, '-t', '3', '-vf', 'scale=2160:-2,pad=2160:3840:0:(oh-ih)/2,fps=30', '-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '35', '-pix_fmt', 'yuv420p', '-an', k4])
  const b = await chromium.launch()
  const logs = []
  const open = async (init, fast) => {
    const p = await (await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL' })).newPage()
    p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    if (init) await p.addInitScript(init)
    await p.goto(url + (fast ? '&detect=yunet:0,side:640,rate:5' : ''))
    await p.waitForTimeout(800)
    return p
  }
  const shot = (p) => p.evaluate(() => document.querySelector('.view canvas').toDataURL())
  const ink = (p, sel) => p.evaluate((s) => { const c = document.querySelector(s); const d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data; let n = 0; for (let i = 3; i < d.length; i += 4) if (d[i] > 0) n++; return n }, sel)
  // The player frozen: no frame callbacks, and a time that stands still once [window.__freeze] is set.
  const FREEZE = () => {
    HTMLVideoElement.prototype.requestVideoFrameCallback = function () { return 0 }
    const d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'currentTime')
    Object.defineProperty(HTMLMediaElement.prototype, 'currentTime', {
      get() { return typeof window.__freeze === 'number' ? window.__freeze : d.get.call(this) },
      set(v) { d.set.call(this, v) },
    })
    // "Playing" (paused is false) over a picture that does not move: the browser's own pause() and play() still count.
    const pd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'paused')
    Object.defineProperty(HTMLMediaElement.prototype, 'paused', { get() { return typeof window.__freeze === 'number' && !window.__paused ? false : pd.get.call(this) } })
    const pause = HTMLMediaElement.prototype.pause, play = HTMLMediaElement.prototype.play
    HTMLMediaElement.prototype.pause = function () { window.__paused = true; return pause.call(this) }
    HTMLMediaElement.prototype.play = function () { window.__paused = false; return play.call(this) }
    // A reload held back: no frame (readyState 0) while window.__hold is set.
    const rd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'readyState')
    Object.defineProperty(HTMLMediaElement.prototype, 'readyState', { get() { return window.__hold ? 0 : rd.get.call(this) } })
  }
  try {
    // ---- 1. frozen player: the eye, the guides and the detection's result all redraw; the player is paused and says so
    let p = await open(FREEZE, true)
    await F.openEditor(p, portrait)
    await p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
    // Pressed play DURING the detection, then it stops moving.
    await p.evaluate(() => { window.__onitStallMs = 1e9 })
    await F.turnOn(p)
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    // Play is on while the faces are found (tests/playdet.cjs plays it and checks the picture), the old lock and its hint are gone.
    if (await p.isDisabled('.transport .round')) fail('Play is off while the faces are being found')
    if (await p.$('.play-hint')) fail('the old play lock hint is back')
    await p.evaluate(async () => { const v = document.querySelector('video'); v.currentTime = 3; await new Promise((r) => v.addEventListener('seeked', r, { once: true })); v.pause(); window.__freeze = 3; window.__paused = false })
    await F.waitDetected(p)
    if ((await F.state(p)) === 'blocked') fail('the detection was blocked')
    if (await p.isDisabled('.transport .round')) fail('Play stays off after the detection')
    await p.click('.top-more')
    if (!(await p.$('.top-menu .blur-view'))) fail('no tracks: the test clip has no faces found')
    await p.keyboard.press('Escape')
    // The picture is redrawn with the blur although the player does not move (before: it kept the unblurred frame drawn before the detection ended).
    if (await p.evaluate(() => document.querySelector('video').paused)) fail('the player is not playing (the test needs it to be)')
    const blurred = await shot(p)
    await F.tapMenu(p, '.blur-view')
    await p.waitForTimeout(400)
    const original = await shot(p)
    if (original === blurred) fail('the eye did nothing over the frozen player')
    if (!(await p.$('.orig-badge'))) fail('"original" on, and no label says so: ' + (await p.evaluate(() => document.querySelector('.blur-view')?.outerHTML + ' // ' + document.querySelector('.view')?.innerHTML.replace(/<canvas[^>]*>/g, '').slice(0, 300))))
    await F.tapMenu(p, '.blur-view')
    await p.waitForTimeout(400)
    if ((await shot(p)) !== blurred) fail('the blur view back on does not show the blurred picture again')
    if (await p.$('.orig-badge')) fail('the "original" label stays with the blur view on')
    // The guides over the video.
    const before = await ink(p, '.view canvas.layer:not(.rings)')
    await F.tapMenu(p, '.safe-toggle')
    await p.waitForTimeout(500)
    const after = await ink(p, '.view canvas.layer:not(.rings)')
    if (!(after > before)) fail(`the guides draw nothing over the video (${before} -> ${after})`)
    await F.tapMenu(p, '.safe-toggle')
    await p.evaluate(() => { window.__onitStallMs = 1500 })
    // The frozen player: paused after a while, the transport says so, a notice with a retry.
    await p.waitForSelector('.preview-stalled', { timeout: 15000 }).catch(async (e) => fail('no stall notice: ' + JSON.stringify(await p.evaluate(() => { const v = document.querySelector('video'); return [v.paused, window.__paused, window.__freeze, window.__onitStallMs, v.readyState, v.seeking, v.ended, v.error && v.error.code] }))))
    if ((await p.getAttribute('.export-bar ~ * .round, .transport .round', 'aria-label').catch(() => null)) === 'השהה') fail('the transport still says "playing" over a frozen picture')
    if (!(await p.evaluate(() => document.querySelector('video').paused))) fail('the stalled player was not paused')
    // The "original" label is the top thing at its place, over the stall notice too.
    await F.tapMenu(p, '.blur-view')
    await p.waitForTimeout(300)
    const top = await p.evaluate(() => { const b = document.querySelector('.orig-badge'); if (!b) return 'none'; const r = b.getBoundingClientRect(); const e = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2); return e && e.closest('.orig-badge') ? 'badge' : (e ? e.className : 'null') })
    if (top !== 'badge') fail('the "original" label is covered by: ' + top)
    await F.tapMenu(p, '.blur-view')
    console.log('frozen player: eye, guides and the detection redraw; paused with a notice')
    await p.screenshot({ path: `${out}/1_stalled.png` })

    // ---- 2. the blurred preview cannot be drawn: covered, never the raw video; retry brings it back
    p = await open()
    await F.openEditor(p, portrait)
    await p.waitForFunction(() => document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
    await p.evaluate(() => { window.__onitFailPreview = true })
    await p.evaluate(() => document.querySelector('video').currentTime = 1)
    await p.waitForSelector('.preview-cover', { timeout: 10000 })
    const cover = await p.evaluate(() => { const c = document.querySelector('.preview-cover'), r = c.getBoundingClientRect(), v = document.querySelector('.view').getBoundingClientRect(); return { covers: r.width >= v.width - 1 && r.height >= v.height - 1, bg: getComputedStyle(c).backgroundColor, text: c.textContent } })
    if (!cover.covers || cover.bg === 'rgba(0, 0, 0, 0)') fail('the failed preview is not covered: ' + JSON.stringify(cover))
    if (!cover.text.includes('לא זמינה')) fail('the cover says: ' + cover.text)
    // The video element itself is never visible.
    const vis = await p.evaluate(() => { const r = document.querySelector('.screen > video').getBoundingClientRect(); const e = document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2); return e && e.closest('.view') ? 'covered' : (e ? e.tagName + '.' + e.className : 'null') })
    if (vis !== 'covered') fail('the raw video element is not covered by the picture: ' + vis)
    await p.evaluate(() => { window.__onitFailPreview = false })
    await p.click('.preview-cover .btn')
    await p.waitForTimeout(500)
    if (await p.$('.preview-cover')) fail('Try again leaves the cover')
    console.log('failed renderer: covered, retry works')

    // ---- 2b. the player reloaded and its frame gone while the faces are found: the old (unblurred) picture is covered, never shown
    p = await open(FREEZE, true)
    await F.openEditor(p, portrait)
    await p.waitForFunction(() => document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
    await p.waitForTimeout(500)
    await F.turnOn(p)
    await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
    await p.evaluate(() => { window.__hold = true })
    await F.waitDetected(p)
    await p.waitForSelector('.preview-cover', { timeout: 10000 }).catch(() => fail('the frame is gone and the old picture is not covered'))
    const txt = await p.textContent('.preview-cover')
    if (!txt.includes('נטענת')) fail('the cover says: ' + txt)
    if (await p.$('.orig-badge')) fail('a label over the cover')
    await p.evaluate(() => { window.__hold = false })
    // (With the frame back the cover may go by itself before the tap lands: only a button that stays and cannot be tapped is a failure.)
    await p.click('.preview-cover .btn', { timeout: 5000 }).catch(async (e) => { if (await p.$('.preview-cover')) throw e })
    await p.waitForFunction(() => !document.querySelector('.preview-cover'), null, { timeout: 15000 }).catch(() => fail('the cover stays after the picture is back'))
    console.log('a gone frame: covered, back with the picture')

    // ---- 2c. only the time is frozen (the player really plays), and the reload is slow: the transport says Play and the sounds stop
    const TIME_ONLY = () => {
      const d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'currentTime')
      Object.defineProperty(HTMLMediaElement.prototype, 'currentTime', { get() { return typeof window.__freeze === 'number' ? window.__freeze : d.get.call(this) }, set(v) { d.set.call(this, v) } })
      // A slow reload: the source is set 3 s late.
      const sd = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src')
      Object.defineProperty(HTMLMediaElement.prototype, 'src', { get() { return sd.get.call(this) }, set(v) { if (window.__slowSrc && v) setTimeout(() => sd.set.call(this, v), 3000); else sd.set.call(this, v) } })
    }
    p = await open(TIME_ONLY)
    await F.openEditor(p, portrait)
    await p.waitForFunction(() => document.querySelector('video')?.readyState >= 2 && window.__onitSched, null, { timeout: 30000 })
    await p.evaluate(() => { window.__onitSched.start = () => { window.__sched = true }; window.__onitSched.stop = () => { window.__sched = false } })
    await p.evaluate(async () => { const v = document.querySelector('video'); v.loop = true; await v.play(); window.__sched = true; window.__onitStallMs = 1200; window.__slowSrc = true; window.__freeze = v.currentTime })
    await p.waitForFunction(() => document.querySelector('video').readyState === 0, null, { timeout: 15000 }).catch(() => fail('the frozen player was not reloaded'))
    await p.waitForTimeout(300)
    const rs = await p.evaluate(() => ({ label: document.querySelector('.transport .round')?.getAttribute('aria-label'), paused: document.querySelector('video').paused, sched: window.__sched }))
    if (rs.label !== 'נגן' || !rs.paused || rs.sched) fail('during a slow reload the transport or the sounds still run: ' + JSON.stringify(rs))
    console.log('slow reload: Play shown, sounds stopped')

    // ---- 3. a 4K frame is drawn at most 1280 px
    p = await open()
    await F.openEditor(p, k4)
    await p.waitForFunction(() => document.querySelector('video')?.readyState >= 2, null, { timeout: 60000 })
    await p.waitForTimeout(500)
    const dim = await p.evaluate(() => { const c = document.querySelector('.view canvas'); return [c.width, c.height] })
    if (Math.max(...dim) > 1280 || Math.max(...dim) < 600) fail('the preview of a 4K video is ' + dim)
    console.log('4K preview canvas:', dim.join('x'))
    console.log('playback: ok')
  } catch (e) {
    console.log(logs.slice(-15).join('\n'))
    throw e
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
