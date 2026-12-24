// The export's stats panel: while a video is exported a tap on the percentage opens tiles (encode speed
// with a chart, frames done of the total, what a frame's blur costs with a chart, the encoder, the time),
// "more details" slide open (the sound's steps, the size, the bitrate), an (i) explains a tile and Copy puts
// a report for an agent on the clipboard. The pure part (ExportHistory, the report) first. Phone and desktop;
// Hebrew and English.
// Run: node tests/exportstats.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
const F = require('./flow.cjs')
require('./langpatch.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv
const fail = (m) => { throw new Error(m) }

/** The open panel's layout: a row's tiles equally tall, nothing sticking out of its tile or cut, the charts across their tile from two samples on, the live picture never a sliver. */
async function layout(p, name) {
  await p.waitForFunction(() => document.querySelector('[data-testid=export-stats-panel] .stat[data-cell=fps] path.line'), null, { timeout: 10000 }).catch(() => fail(`${name}: no chart line`))
  await p.waitForTimeout(500)
  const bad = await p.evaluate(() => {
    const out = []
    const shown = (e) => e.checkVisibility({ checkVisibilityCSS: true, checkOpacity: true })
    for (const row of document.querySelectorAll('[data-testid=export-stats-panel] .stats-row')) {
      if (!shown(row)) continue
      const hs = [...row.children].map((c) => Math.round(c.getBoundingClientRect().height))
      if (Math.max(...hs) - Math.min(...hs) > 1) out.push('row heights ' + hs)
      for (const tile of row.children) {
        const t = tile.getBoundingClientRect()
        for (const e of tile.querySelectorAll('.stat-value, .stat-value .num, .stat-value .unit, .stat-sub, .stat-bar, svg.stat-chart')) {
          const r = e.getBoundingClientRect()
          if (r.left < t.left - 1 || r.right > t.right + 1 || r.bottom > t.bottom + 1) out.push(tile.dataset.cell + ' sticks out: ' + e.className.baseVal + e.className)
        }
        const v = tile.querySelector('.stat-value')
        if (v.scrollWidth > v.clientWidth + 1) out.push(tile.dataset.cell + ' is cut: ' + v.textContent)
        const svg = tile.querySelector('svg.stat-chart'), line = svg?.querySelector('path.line')
        if (line) {
          const a = svg.getBoundingClientRect(), b = line.getBoundingClientRect()
          if (Math.abs(a.left - b.left) > 2 || Math.abs(a.right - b.right) > 2) out.push(`${tile.dataset.cell} chart ${b.left}..${b.right} of ${a.left}..${a.right}`)
        }
      }
    }
    const c = document.querySelector('.live:not(.empty) canvas')
    if (c) {
      const h = c.getBoundingClientRect().height, natural = (c.parentElement.clientWidth * c.height) / c.width
      if (h < Math.min(180, natural) - 1) out.push(`the live picture is ${h} px`)
    }
    return out
  })
  if (bad.length) fail(`${name}: ${bad.join('; ')}`)
}

/** The bar and Cancel are on the screen, whole and not covered, without scrolling, on the phones' sizes. */
async function footer(p, name, stage, back) {
  for (const [w, h] of [[360, 640], [360, 800], [412, 915]]) {
    await p.setViewportSize({ width: w, height: h })
    await p.evaluate(() => window.scrollTo(0, 0))
    await p.waitForTimeout(350)
    const bad = await p.evaluate(() => {
      const c = document.querySelector('.export-cancel'), bar = document.querySelector('.progress-foot .progress')
      if (!c || !bar) return 'the export is over'
      for (const [what, e] of [['Cancel', c], ['the bar', bar]]) {
        const r = e.getBoundingClientRect()
        if (r.top < 0 || r.bottom > innerHeight + 0.5 || r.left < 0 || r.right > innerWidth + 0.5) return `${what} ${r.top}..${r.bottom} of ${innerHeight}`
      }
      const r = c.getBoundingClientRect()
      if (r.height < 40) return 'Cancel is ' + r.height
      const top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
      return c.contains(top) ? '' : 'Cancel is covered by ' + top?.outerHTML.slice(0, 160)
    })
    if (bad) fail(`${name} ${stage} ${w}x${h}: ${bad}`)
  }
  await p.setViewportSize(back)
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  // ---- the pure part
  const S = await import('../src/lib/export-stats.ts')
  const facts = { srcWidth: 1920, srcHeight: 1080, width: 1080, height: 1920, codec: 'avc', encoder: 'hardware', bitrate: 8e6, fps: 30, totalFrames: 300, audio: ['copy'] }
  const h = new S.ExportHistory(facts)
  // 30 frames a second at 4 ms of blur each, for 3 s (a sample every 250 ms).
  let last
  for (let i = 0; i <= 12; i++) last = h.add({ atMs: 1000 + i * 250, frames: i * 7.5, blurFrames: i * 7.5, blurMs: i * 7.5 * 4 })
  if (Math.abs(last.fps - 30) > 0.5) fail('fps ' + last.fps)
  if (Math.abs(last.blurMs - 4) > 0.1) fail('blur ' + last.blurMs)
  if (Math.abs(last.fpsAvg - 30) > 0.5) fail('avg ' + last.fpsAvg)
  // About four samples a second for the charts, the value each still the last second's.
  if (last.fpsHistory.length !== 12) fail('history ' + last.fpsHistory.length)
  if (last.fpsHistory.some((v) => Math.abs(v - 30) > 3)) fail('a sample is not the last second: ' + last.fpsHistory)
  // Dropped (cut) frames count as frames done but not in the blur's time.
  const g = new S.ExportHistory(facts)
  g.add({ atMs: 0, frames: 0, blurFrames: 0, blurMs: 0 })
  const c = g.add({ atMs: 1500, frames: 60, blurFrames: 30, blurMs: 90 })
  if (Math.abs(c.blurMs - 3) > 0.01 || Math.abs(c.fps - 40) > 0.5) fail(`cut frames: ${c.blurMs} ${c.fps}`)
  // A long export stays whole in the charts: thinned, never cut off at its start (frames speed up over time here).
  const k = new S.ExportHistory(facts)
  let kept
  for (let i = 0; i <= 2000; i++) kept = k.add({ atMs: i * 1000, frames: i * i, blurFrames: i * i, blurMs: i })
  if (kept.fpsHistory.length < 60 || kept.fpsHistory.length > 120) fail('the history kept ' + kept.fpsHistory.length)
  if (kept.fpsHistory[0] !== 1) fail('the first sample is gone: ' + kept.fpsHistory[0])
  const steps = kept.fpsHistory.slice(1).map((v, i) => v - kept.fpsHistory[i])
  if (Math.max(...steps) !== Math.min(...steps)) fail('the samples are not evenly spread: ' + steps)
  const report = S.exportReport(last, { app: 'ONIT Web 2.0 (test)', device: ['browser: test'], elapsedSec: 12, percent: 40 })
  for (const key of ['encode_fps:', 'frames:', 'blur_ms_per_frame:', 'encoder: WebCodecs, hardware', 'audio_steps: copy', 'output: 1080x1920, H.264, 8.0 Mbps']) if (!report.includes(key)) fail('the report lacks ' + key)

  const b = await chromium.launch()
  const logs = []
  try {
    for (const [name, viewport, locale, mobile] of [['desktop', { width: 1280, height: 800 }, 'en-US', false], ['phone', { width: 390, height: 844 }, 'he-IL', true]]) {
      const ctx = await b.newContext({ viewport, locale, hasTouch: mobile, isMobile: mobile, deviceScaleFactor: mobile ? 2 : 1, permissions: ['clipboard-read', 'clipboard-write'] })
      const p = await ctx.newPage()
      p.on('console', (m) => logs.push(`[${m.type()}] ${m.text()}`))
      p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
      // ?detect pins a light detection: the layout and the export are tested here, not detection.
      await p.goto(url + (url.includes('?') ? '&' : '?') + 'detect=yunet:0,side:320,rate:2')
      await F.startBlur(p, video)
      await p.waitForSelector('.editor .tabs', { timeout: 120000 })
      await p.click('.export-bar .btn.primary')
      await p.click('.export-go')
      // The percentage is a button: closed to start with, nothing of the panel is visible.
      await p.waitForSelector('.stats-toggle', { timeout: 60000 })
      if (await p.isVisible('[data-testid=export-stats-panel] .stat')) fail(`${name}: the panel is open before the tap`)
      await footer(p, name, 'closed', viewport)
      await p.click('.stats-toggle')
      await p.waitForSelector('[data-testid=export-stats-panel] .stat[data-cell=fps]', { state: 'visible', timeout: 30000 }).catch(async () => {
        // A very fast export may be over: it is retried slower (the next lines need it running).
        fail(`${name}: no stats panel while exporting (done already? ${await p.isVisible('.result')})`)
      })
      const cells = await p.$$eval('.stats-row.big .stat, .stats-row.mid .stat', (e) => e.map((x) => x.dataset.cell))
      if (cells.join() !== 'fps,frames,blur,encoder,time') fail(`${name}: tiles ${cells}`)
      await layout(p, name)
      const value = (cell) => p.$eval(`.stat[data-cell=${cell}] .stat-value`, (e) => e.textContent.trim())
      const vals = {}
      for (const cell of ['fps', 'frames', 'blur', 'encoder', 'time']) vals[cell] = await value(cell)
      if (!/^\d/.test(vals.fps) || !/fps/.test(vals.fps)) fail(`${name}: fps "${vals.fps}"`)
      if (!/^\d+\/\d+$/.test(vals.frames)) fail(`${name}: frames "${vals.frames}"`)
      if (!/ms/.test(vals.blur)) fail(`${name}: blur "${vals.blur}"`)
      if (!/H\.264|HEVC/.test(vals.encoder)) fail(`${name}: encoder "${vals.encoder}"`)
      if (!/^\d+:\d\d/.test(vals.time)) fail(`${name}: time "${vals.time}"`)
      console.log(name, JSON.stringify(vals))
      await footer(p, name, 'open', viewport)
      await p.screenshot({ path: `${out}/${name}_1_panel.png` })
      // The numbers move: the frames done grow.
      const f0 = Number(vals.frames.split('/')[0])
      await p.waitForFunction((f) => { const t = document.querySelector('.stat[data-cell=frames] .stat-value'); return t && Number(t.textContent.trim().split('/')[0]) > f }, f0, { timeout: 20000 }).catch(() => {
        if (!f0) fail(`${name}: the frames done did not grow`)
      })
      // An (i): a bubble, inside the screen, gone on a tap elsewhere.
      await p.click('.stat[data-cell=encoder] .stat-label')
      await p.waitForSelector('.stat-tip', { timeout: 3000 })
      const box = await p.$eval('.stat-tip', (e) => { const r = e.getBoundingClientRect(); return [r.left, r.right, innerWidth, e.textContent.trim().length] })
      if (box[0] < -1 || box[1] > box[2] + 1 || box[3] < 10) fail(`${name}: the tip ${box}`)
      await p.click('.live, .card .small', { force: true }).catch(() => {})
      // More details: the sound's steps and the size.
      if (await p.isVisible('.stat[data-cell=audio]')) fail(`${name}: details open before the tap`)
      await p.click('.stats-more-btn')
      await p.waitForSelector('.stat[data-cell=audio]', { state: 'visible', timeout: 3000 })
      const audio = await value('audio'), size = await value('size'), bitrate = await value('bitrate')
      if (audio.length < 3) fail(`${name}: audio "${audio}"`)
      // The size doesn't change in a plain export: said once.
      if (!/^\D*\d+×\d+\D* · (ללא שינוי|unchanged)$/.test(size) || !/Mbps/.test(bitrate)) fail(`${name}: size "${size}" bitrate "${bitrate}"`)
      await layout(p, name)
      await p.screenshot({ path: `${out}/${name}_2_details.png` })
      await footer(p, name, 'details', viewport)
      // Copy: the report on the clipboard.
      await p.click('.stats-copy')
      // The report is made with the device's details (asked for first): it lands on the clipboard a moment after the tap.
      // Polled from here: a promise in waitForFunction is true at once, before the report is there.
      let text = ''
      for (let i = 0; i < 100 && !text.startsWith('# ONIT export stats'); i++) {
        await p.waitForTimeout(100)
        text = await p.evaluate(() => navigator.clipboard.readText())
      }
      if (!text.startsWith('# ONIT export stats (web)') || !/encode_fps:/.test(text) || !/audio_steps:/.test(text)) fail(`${name}: the copied report: ${text.slice(0, 120)}`)
      // The percentage closes it again.
      await p.click('.stats-toggle')
      await p.waitForFunction(() => !document.querySelector('[data-testid=export-stats-panel] .stat[data-cell=fps]')?.checkVisibility?.({ checkVisibilityCSS: true }) || document.querySelector('.stats-toggle')?.getAttribute('aria-expanded') === 'false')
      if ((await p.getAttribute('.stats-toggle', 'aria-expanded')) !== 'false') fail(`${name}: the panel did not close`)
      await p.waitForSelector('.result video, .card.error', { timeout: 300000 })
      if (await p.$('.card.error')) fail(`${name}: the export failed: ${await p.textContent('.card.error')}`)
      await ctx.close()
    }
    console.log('PASS')
  } finally {
    fs.writeFileSync(`${out}/console.txt`, logs.join('\n'))
    await b.close()
  }
})().catch((e) => { console.error(e); process.exit(1) })
