// What the web app does so that an iPhone (WebKit, a tab with little memory) doesn't lose the page at the start of a face blur (Normal detection):
//  1. the Ready screen's player is let go of when the analysis starts (a 4K player holds a decoder and frames beside the analysis' own decoder);
//  2. the analysis leaves a note in the tab's session storage while it runs and takes it out when it ends, is cancelled or the page is left on purpose;
//  3. a page the browser killed under the analysis (the note is still there at the next start) says so on the home screen, with details to copy, and only once;
//  4. a 4K 60 fps clip starts (Normal: no second decode, no tiles) and can be cancelled.
// Run: node tests/iosmem.cjs <url> <sample video> <out dir>   (needs ffmpeg for the 4K clip)
const { chromium } = require('playwright')
const fs = require('fs')
const os = require('os')
const path = require('path')
const { execFileSync } = require('child_process')
const [, , url, video, out] = process.argv
const KEY = 'onit.analysis.running'
const PHONE = { viewport: { width: 393, height: 852 }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: 'he-IL' }
let failed = false
const fail = (m) => { console.log('FAIL', m); failed = true }
const ok = (c, m) => { if (!c) fail(m); else console.log('ok', m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'iosmem-'))
  const big = path.join(dir, 'uhd60.mp4')
  execFileSync('ffmpeg', ['-y', '-loglevel', 'error', '-f', 'lavfi', '-i', 'testsrc2=size=3840x2160:rate=60', '-t', '2', '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', big])
  const b = await chromium.launch({ args: ['--autoplay-policy=no-user-gesture-required'] })
  const open = async (init) => {
    const ctx = await b.newContext(PHONE)
    if (init) await ctx.addInitScript(init)
    const p = await ctx.newPage()
    const logs = []
    p.on('console', (m) => logs.push(m.text()))
    p.on('pageerror', (e) => logs.push('[pageerror] ' + e.message))
    return { ctx, p, logs }
  }
  const note = (p) => p.evaluate((k) => sessionStorage.getItem(k), KEY)
  try {
    // 1 + 2: the player is released, the note is there while it runs and gone at the end.
    {
      const { ctx, p } = await open()
      await p.goto(url)
      await p.setInputFiles('.hero input[type=file]', video)
      await p.waitForSelector('.ready video')
      await p.waitForFunction(() => document.querySelector('.ready video')?.readyState >= 1, null, { timeout: 20000 })
      const player = await p.evaluateHandle(() => document.querySelector('.ready video'))
      ok((await note(p)) === null, 'no note before an analysis')
      await p.click('.blur-faces')
      await p.waitForSelector('.analyze')
      // load() without a source passes through NETWORK_NO_SOURCE before it settles on NETWORK_EMPTY (the media element's resource
      // selection waits for a stable state), so a busy runner can read the in-between value: wait for the settled one.
      const released = await player.evaluate((v) => new Promise((done) => {
        const end = Date.now() + 5000
        const check = () => (!v.getAttribute('src') && v.networkState === 0) ? done(true) : Date.now() > end ? done(false) : setTimeout(check, 50)
        check()
      }))
      ok(released, 'the Ready screen\'s player let go of its video when the analysis started')
      await p.waitForFunction((k) => sessionStorage.getItem(k) !== null, KEY, { timeout: 5000 }).catch(() => {})
      const n = JSON.parse((await note(p)) ?? 'null')
      ok(n && n.mode === 'normal' && n.mb > 0 && Math.abs(Date.now() - n.at) < 60000, 'a note while the analysis runs: ' + JSON.stringify(n))
      await p.waitForSelector('.editor, .card.error, .no-faces', { timeout: 300000 })
      ok((await p.$('.card.error')) === null, 'the analysis ended without an error')
      ok((await note(p)) === null, 'no note after the analysis')
      await ctx.close()
    }
    // 2b: a person's reload in the middle (pagehide) leaves no note and no message.
    {
      const { ctx, p } = await open()
      await p.goto(url)
      await p.setInputFiles('.hero input[type=file]', video)
      await p.waitForSelector('.ready')
      await p.click('.blur-faces')
      await p.waitForSelector('.analyze')
      await p.waitForFunction((k) => sessionStorage.getItem(k) !== null, KEY, { timeout: 5000 }).catch(() => {})
      ok((await note(p)) !== null, 'the note is there before the reload')
      await p.reload()
      await p.waitForSelector('.hero')
      ok((await note(p)) === null, 'a reload on purpose leaves no note')
      ok((await p.$('.card.error')) === null, 'a reload on purpose shows no message')
      await ctx.close()
    }
    // 3: a note left by a killed page (no pagehide) is told once, with details.
    {
      const { ctx, p } = await open(() => {
        if (!sessionStorage.getItem('iosmem.seen')) {
          sessionStorage.setItem('iosmem.seen', '1')
          sessionStorage.setItem('onit.analysis.running', JSON.stringify({ at: Date.now() - 5000, mode: 'normal', mb: 180 }))
        }
      })
      await p.goto(url)
      await p.waitForSelector('.card.error')
      const text = await p.textContent('.card.error')
      ok(/הדפדפן סגר את הדף באמצע זיהוי הפנים/.test(text), 'the home screen says the browser closed the page: ' + text.slice(0, 80))
      ok((await p.$('.error-details-toggle')) !== null, 'the details can be opened and copied')
      await p.click('.error-details-toggle')
      const det = await p.textContent('.error-details-text')
      ok(/interrupted/.test(det) && /180 MB/.test(det) && /normal/.test(det), 'the details say what ran: ' + det.split('\n')[1])
      ok((await note(p)) === null, 'the note is taken out')
      await p.reload()
      await p.waitForSelector('.hero')
      ok((await p.$('.card.error')) === null, 'told once')
      await p.screenshot({ path: `${out}/killed.png` })
      await ctx.close()
    }
    // 4: a 4K 60 fps clip, Normal detection: it starts, no tiles, no second decode, and cancelling leaves no note.
    {
      const { ctx, p, logs } = await open()
      await p.goto(url)
      await p.setInputFiles('.hero input[type=file]', big)
      await p.waitForSelector('.ready')
      await p.click('.blur-faces')
      await p.waitForSelector('.analyze')
      await p.waitForFunction(() => /^[1-9]/.test(document.querySelector('.analyze .big-num')?.textContent ?? '') || document.querySelector('.editor, .card.error, .no-faces'), null, { timeout: 120000 })
      ok((await p.$('.card.error')) === null, 'the 4K clip started without an error')
      ok(logs.some((l) => /video 3840x2160/.test(l)), 'it read as 3840x2160')
      ok(!logs.some((l) => /tiles/.test(l)), 'Normal detection runs no tiles')
      if (await p.$('.analyze')) {
        await p.click('.analyze .btn.tonal')
        await p.waitForSelector('.ready')
      }
      ok((await note(p)) === null, 'no note after cancelling')
      await ctx.close()
    }
  } catch (e) {
    fail(String(e && e.stack || e))
  } finally {
    await b.close()
    fs.rmSync(dir, { recursive: true, force: true })
  }
  if (failed) process.exit(1)
  console.log('iosmem done')
})()
