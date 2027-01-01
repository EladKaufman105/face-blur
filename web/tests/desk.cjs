// The computer layout (from 1101x540). Across window sizes and video shapes: the page never scrolls, the whole timeline and Export are
// in view, the number of columns, no control wider than a column, the status lines in view (also with the panel closed). Then: a
// subtitle tapped on the timeline opens in the text column and the columns stay, the lines after an open line are readable, the home
// screen's drop hint, and a window resized over the thresholds keeps the typed text and the focus.
// Run: node tests/desk.cjs <url> <landscape video with faces> <portrait video> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const F = require('./flow.cjs')
const { execFileSync } = require('child_process')
const [, , url, wide, tall, out] = process.argv
const fail = (m) => { throw new Error(m) }
const SIZES = [[1101, 700], [1280, 600], [1366, 650], [1440, 780], [1920, 960], [2560, 1300]]
// Columns a tall video's panel has at each size; a wide or square video keeps tabs.
const TALL_COLS = [1, 2, 2, 2, 3, 3]
// How many tools each group has side by side.
const TOOLS = { faces: 2, edit: 2, picture: 3, subs: 3, sound: 3 }
const GROUPS = Object.keys(TOOLS)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const square = `${out}/square.mp4`
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-i', wide, '-t', '6', '-vf', 'crop=ih:ih', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-c:a', 'aac', square])
  const srt = `${out}/lines.srt`
  const stamp = (ms) => `00:00:0${Math.floor(ms / 1000)},${String(ms % 1000).padStart(3, '0')}`
  fs.writeFileSync(srt, Array.from({ length: 8 }, (_, i) => `${i + 1}\n${stamp(i * 600 + 50)} --> ${stamp(i * 600 + 550)}\nשורה מספר ${i + 1}\n`).join('\n'))
  const b = await chromium.launch()
  try {
    for (const [shape, video] of [['portrait', tall], ['landscape', wide], ['square', square]]) {
      const ctx = await b.newContext({ viewport: { width: 1366, height: 650 }, locale: 'he-IL', colorScheme: 'dark' })
      const p = await ctx.newPage()
      p.setDefaultTimeout(60000)
      const errors = []
      p.on('pageerror', (e) => errors.push(e.message))
      await p.goto(url)
      await p.waitForTimeout(800)
      if (shape === 'portrait' && !(await p.isVisible('.hero .drop-hint'))) fail('home: the drop hint does not show')
      await F.startBlur(p, video)
      await F.waitDetected(p, 600000)
      await p.click('.tabs [data-g=subs]')
      await p.setInputFiles('.srt-import input', srt)
      await p.waitForSelector('.line-row', { state: 'attached' })
      for (let i = 0; i < SIZES.length; i++) {
        const [w, h] = SIZES[i]
        await p.setViewportSize({ width: w, height: h })
        for (const g of GROUPS) {
          const want = shape === 'portrait' ? Math.min(TALL_COLS[i], TOOLS[g]) : 1
          const tag = `${shape} ${w}x${h} ${g}`
          await F.openTab(p, g)
          await p.waitForTimeout(350)
          const m = await p.evaluate(() => {
            const inView = (e) => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && r.top >= -1 && r.left >= -1 && r.bottom <= innerHeight + 1 && r.right <= innerWidth + 1 }
            const shown = (s) => [...document.querySelectorAll(s)].filter((e) => e.getClientRects().length)
            return {
              scroll: [document.documentElement.scrollWidth - innerWidth, document.documentElement.scrollHeight - innerHeight],
              tl: shown('.tl').every(inView) && shown('.tl').length === 1,
              exp: shown('.export-bar .btn.primary').every(inView) && shown('.export-bar .btn.primary').length === 1,
              status: shown('.status-strip, .dn-card').filter((e) => !inView(e)).map((e) => e.className),
              cols: new Set(shown('.side .panel-body .tool-col[role=region]').map((e) => Math.round(e.getBoundingClientRect().left))).size || 1,
              wideControls: shown('.side :is(button, .chips, .segmented, input, textarea, select, .p-row), .export-bar .btn').map((e) => [e.className, Math.round(e.getBoundingClientRect().width)]).filter(([, x]) => x > 462),
            }
          })
          if (m.scroll[0] > 0 || m.scroll[1] > 0) fail(tag + ': the page scrolls ' + m.scroll)
          if (!m.tl) fail(tag + ': the timeline is not whole on screen')
          if (!m.exp) fail(tag + ': Export is not on screen')
          if (m.status.length) fail(tag + ': a status line is off screen: ' + m.status)
          if (m.cols !== want) fail(tag + `: ${m.cols} columns, expected ${want}`)
          if (m.wideControls.length) fail(tag + ': controls wider than their natural width: ' + JSON.stringify(m.wideControls.slice(0, 4)))
        }
        await p.screenshot({ path: `${out}/${shape}-${w}.png` })
        // The panel closed: Export, the timeline and the status lines are still in view.
        await p.click('.panel-close')
        await p.waitForTimeout(350)
        const hidden = await p.evaluate(() => [...document.querySelectorAll('.status-strip, .dn-card, .tl, .export-bar .btn.primary')].filter((e) => e.getClientRects().length)
          .filter((e) => { const r = e.getBoundingClientRect(); return r.top < -1 || r.bottom > innerHeight + 1 || r.right > innerWidth + 1 }).map((e) => e.className))
        if (hidden.length) fail(`${shape} ${w}x${h} closed panel: off screen: ${hidden}`)
        await p.click('.tabs [data-g=subs]')
        await p.waitForSelector('.panel:not([hidden]) .panel-body')
      }
      if (shape === 'portrait') {
        await p.setViewportSize({ width: 1366, height: 650 })
        await F.openTab(p, 'faces')
        await p.waitForTimeout(400)
        // A subtitle tapped on the timeline: its line opens in the text column, and the columns stay.
        await F.openTab(p, 'subs')
        await p.locator('.tl-cue').first().click()
        await p.waitForSelector('.tool-col[data-sec=list] .clip.open .line-input')
        await p.waitForTimeout(600)
        const t = await p.evaluate(() => {
          const col = document.querySelector('.tool-col[data-sec=list]'), c = col.getBoundingClientRect(), o = col.querySelector('.clip.open').getBoundingClientRect()
          return { regions: document.querySelectorAll('.side .tool-col[role=region]').length, side: !!document.querySelector('.cue-side'), top: o.top - c.top, value: col.querySelector('.line-input').value,
            read: [...col.querySelectorAll('.clip.closed')].filter((e) => { const r = e.getBoundingClientRect(); return r.top >= c.top && r.bottom <= c.bottom + 1 }).length }
        })
        if (t.side || t.regions < 3 || t.value !== 'שורה מספר 1') fail('a tap on the timeline did not open the line in the text column: ' + JSON.stringify(t))
        if (t.top < 0 || t.top > 40) fail('the open line was not scrolled to the top of its column: ' + t.top)
        await p.screenshot({ path: `${out}/open-line.png` })
        if (t.read < 2) fail('with a line open, fewer than two more lines are readable: ' + t.read)
        // Over the thresholds and back: the typed text and the focus stay.
        await p.fill('.clip.open .line-input', 'טקסט שהוקלד')
        for (const [w, h] of [[1920, 960], [1101, 700], [1100, 700], [1440, 780], [1101, 539], [1366, 650]]) {
          await p.setViewportSize({ width: w, height: h })
          await p.waitForTimeout(600)
          const f = await p.evaluate(() => ({ focus: document.activeElement?.classList.contains('line-input'), value: document.querySelector('.clip.open .line-input')?.value }))
          if (!f.focus || f.value !== 'טקסט שהוקלד') fail(`after a resize to ${w}x${h}: ` + JSON.stringify(f))
        }
      }
      if (errors.length) fail(shape + ': page errors: ' + errors.join(' | '))
      await ctx.close()
    }
    console.log('PASS')
  } finally {
    await b.close()
  }
})().catch((e) => {
  console.error('FAIL', e.message)
  process.exit(1)
})
