// The helpers of the face-grouping browser tests (reidbrowser.cjs, reidexport.cjs, reidwifi.cjs): a page with the clip's blur on, what the
// editor shows of the people, and an export compared by pixels.
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const fs = require('fs')
const { execFileSync } = require('child_process')

module.exports = (url, out) => {
  /**
   * A page with the clip's blur on. [o.choice]: the stored 'onit.identity'; [o.metered]: the browser says mobile data (and [o.wifiOnly] the
   * person's rule is Wi-Fi only); [o.wait] false: returns as soon as the detection started (a test cancels it).
   */
  async function open(b, clip, detect, o = {}) {
    const ctx = await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'he-IL' })
    // The person's choice about grouping (lib/identity.ts): never made unless given (grouping is then on).
    if (o.choice) await ctx.addInitScript((c) => { try { localStorage.setItem('onit.identity', c) } catch {} }, o.choice)
    if (o.wifiOnly) await ctx.addInitScript(() => { try { localStorage.setItem('onit.models.rule', JSON.stringify({ wifiOnly: true, askOverMb: 50 })) } catch {} })
    // A connection the test moves between mobile data and Wi-Fi (the browser's own 'change' event).
    await ctx.addInitScript((m) => {
      const c = new EventTarget(); c.type = m ? 'cellular' : 'wifi'; c.saveData = false
      Object.defineProperty(navigator, 'connection', { value: c, configurable: true })
      window.__setConn = (t) => { c.type = t; c.dispatchEvent(new Event('change')) }
    }, !!o.metered)
    const p = await ctx.newPage()
    const logs = []
    const requests = []
    p.on('request', (r) => requests.push(r.url()))
    p.on('console', (m) => logs.push(m.text()))
    p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
    await p.goto(url + (url.includes('?') ? '&' : '?') + 'detect=' + detect)
    if (o.wait === false) {
      await F.openEditor(p, clip)
      await F.runDetect(p, { wait: false })
      return { p, logs, requests }
    }
    await F.startBlur(p, clip)
    await p.waitForSelector('.editor, .no-faces, .card.error', { timeout: 900000 })
    const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent).catch(() => null)
    if (err) throw new Error('analysis: ' + err)
    await p.waitForSelector('.faces .face')
    await p.waitForTimeout(800)
    return { p, logs, requests }
  }
  const gray = (f, t, w, h) => execFileSync('ffmpeg', ['-v', 'error', '-ss', String(t), '-i', f, '-frames:v', '1', '-vf', `scale=${w}:${h},format=gray`, '-f', 'rawvideo', '-'], { maxBuffer: 1 << 26 })
  /** Export from the editor and save the file as [name]. */
  async function exportTo(p, name) {
    await p.click('.export-bar .btn.primary')
    await p.click('.export-go')
    await p.waitForSelector('.result video, .card.error', { timeout: 900000 })
    const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent)
    if (err) throw new Error('export: ' + err)
    const href = await p.getAttribute('a[download]', 'href')
    const bytes = await p.evaluate(async (h) => Array.from(new Uint8Array(await (await fetch(h)).arrayBuffer())), href)
    fs.writeFileSync(`${out}/${name}`, Buffer.from(bytes))
    return `${out}/${name}`
  }
  /** The biggest 12 px block's mean difference between two videos' frames at [ts] (the pictures are the same where it is near 0). */
  function maxBlockDiff(a, c, ts, W = 144, H = 252) {
    let most = 0
    for (const t of ts) {
      const x = gray(a, t, W, H), y = gray(c, t, W, H)
      for (let by = 0; by < H; by += 12) for (let bx = 0; bx < W; bx += 12) {
        let d = 0
        for (let yy = by; yy < by + 12; yy++) for (let xx = bx; xx < bx + 12; xx++) d += Math.abs(x[yy * W + xx] - y[yy * W + xx])
        most = Math.max(most, d / 144)
      }
    }
    if (!Number.isFinite(most)) throw new Error('the pictures could not be compared')
    return most
  }
  const state = (p) => p.evaluate(() => ({
    tiles: [...document.querySelectorAll('.faces .face')].map((e) => ({ person: Number(e.dataset.person), segments: Number(e.dataset.segments), off: e.classList.contains('off') })),
    blocks: [...document.querySelectorAll('.tl-face')].map((e) => ({ no: Number(e.dataset.person), a: Number(e.dataset.a), b: Number(e.dataset.b), off: e.classList.contains('off'), multi: e.classList.contains('multi'), row: [...e.parentElement.parentElement.children].indexOf(e.parentElement) })),
  }))
  const reidLine = (logs) => logs.find((l) => /ONIT analyze: reid /.test(l))
  const times = (blocks) => blocks.map((x) => `${x.a.toFixed(3)}-${x.b.toFixed(3)}`).sort()
  const toast = (p) => p.evaluate(() => document.querySelector('.toast')?.textContent ?? '')
  return { chromium, F, open, gray, exportTo, maxBlockDiff, state, reidLine, times, toast }
}
