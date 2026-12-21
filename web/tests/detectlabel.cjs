// The notice over the player while the faces are searched for fits the player box: at 320, 360 and 390 px wide, in Hebrew and English, with a portrait video (a narrow
// picture in a wider box) and a landscape one, with the low-memory play lock on and off, in wider letters too: the label is whole (not cut), inside the player box, centred, at most
// three lines, there is one notice (the lock's hint is part of it, not a second pill), it does not touch the transport, and the covered picture fills the whole video rectangle.
// Run: node tests/detectlabel.cjs <url> <out dir>
const { chromium } = require('playwright')
const fs = require('fs')
const { execFileSync } = require('child_process')
const F = require('./flow.cjs')
const [, , url, out] = process.argv
const fail = (m) => { throw new Error(m) }

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const clips = { portrait: [360, 640], landscape: [640, 360] }
  for (const [k, [w, h]] of Object.entries(clips)) {
    execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', `testsrc2=size=${w}x${h}:rate=10:duration=40`, '-c:v', 'libx264', '-preset', 'ultrafast', '-pix_fmt', 'yuv420p', '-g', '10', '-an', `${out}/${k}.mp4`])
  }
  const b = await chromium.launch()
  const U = url + (url.includes('?') ? '&' : '?') + 'detect=side:640,rate:10,delay:90'
  let n = 0
  const sizes = [[320, 640], [360, 740], [390, 844]]
  try {
    for (const [vw, vh] of sizes) for (const lang of ['he-IL', 'en-US']) for (const clip of ['portrait', 'landscape']) for (const low of [0, 1]) {
      // (Wider letters, as Safari's: on the narrowest widths and one of the clips, to find a label that only just fits.)
      const wide = vw === 320 && clip === 'portrait'
      const tag = `${vw}px ${lang} ${clip} lowmem=${low}${wide ? ' wide-letters' : ''}`
      const ctx = await b.newContext({ viewport: { width: vw, height: vh }, deviceScaleFactor: 2, isMobile: true, hasTouch: true, locale: lang, colorScheme: 'dark' })
      await ctx.route(/huggingface\.co|\.hf\.co/, (r) => r.abort())
      const p = await ctx.newPage()
      await p.addInitScript((l) => { try { localStorage.setItem('onit.lang', l); localStorage.setItem('onit-beta.lang', l) } catch {} }, lang === 'he-IL' ? 'he' : 'en')
      p.on('pageerror', (e) => console.log('[pageerror]', e.message))
      await p.goto(`${U}&lowmem=${low}`)
      await p.waitForTimeout(800)
      await F.openEditor(p, `${out}/${clip}.mp4`)
      await p.waitForFunction(() => document.querySelector('.view canvas')?.width > 0 && document.querySelector('video')?.readyState >= 2, null, { timeout: 30000 })
      if (wide) await p.addStyleTag({ content: '* { letter-spacing: 0.08em !important; word-spacing: 0.1em !important; }' })
      await p.click('.status-on')
      await p.waitForFunction(() => document.querySelector('.status-strip')?.dataset.state === 'detecting', null, { timeout: 30000 })
      await p.waitForSelector('.preview-searching, .play-hint', { timeout: 10000 })
      await p.waitForTimeout(500)
      const m = await p.evaluate(() => {
        const r = (e) => { const x = e.getBoundingClientRect(); return { l: x.left, r: x.right, t: x.top, b: x.bottom, w: x.width, h: x.height } }
        const screen = document.querySelector('.screen'), view = screen.querySelector('.view')
        const labels = [...document.querySelectorAll('.screen .preview-searching, .screen .play-hint')]
        const canvas = view.querySelector('canvas:not(.layer)')
        const tr = document.querySelector('.transport')
        return {
          screen: r(screen), view: r(view), canvas: r(canvas), transport: tr ? r(tr) : null, vw: innerWidth,
          labels: labels.map((e) => ({ cls: e.className, text: e.textContent.trim(), id: e.id, ...r(e), fits: e.scrollWidth <= e.clientWidth + 1, lh: parseFloat(getComputedStyle(e).lineHeight), inView: !!e.closest('.view') })),
          covered: !!view.dataset.covered,
        }
      })
      const sc = m.screen
      if (m.labels.length !== 1) fail(`${tag}: ${m.labels.length} notices, expected one: ` + JSON.stringify(m.labels.map((l) => l.text)))
      const L = m.labels[0]
      if (L.inView) fail(`${tag}: the notice is inside the video rectangle (it would be cut by it)`)
      if (L.l < sc.l - 0.5 || L.r > sc.r + 0.5 || L.t < sc.t - 0.5 || L.b > sc.b + 0.5 || L.l < 0 || L.r > m.vw) fail(`${tag}: the notice is outside the player box: ` + JSON.stringify([L, sc]))
      if (!L.fits) fail(`${tag}: the notice's text is cut (${L.text})`)
      if (Math.abs((L.l + L.r) / 2 - (sc.l + sc.r) / 2) > 1.5) fail(`${tag}: the notice is not centred`)
      if (L.h > L.lh * 3 + 14) fail(`${tag}: the notice is over three lines (${L.h} px)`)
      if (low && !/הנגינה|[Pp]layback/.test(L.text)) fail(`${tag}: the play lock is on and the notice does not say playback waits: ${L.text}`)
      if (low && L.cls.includes('preview-searching') && !/Still finding faces\s·|מחפש פנים\s·/.test(L.text)) fail(`${tag}: the covered label and the hint are not one: ${L.text}`)
      if (!low && /הנגינה|[Pp]layback/.test(L.text)) fail(`${tag}: the hint shows with no play lock: ${L.text}`)
      if (m.transport && L.b > m.transport.t + 0.5 && L.t < m.transport.b) fail(`${tag}: the notice touches the transport`)
      // The covered picture fills the whole video rectangle: its canvas is the view.
      for (const k of ['l', 'r', 't', 'b']) if (Math.abs(m.canvas[k] - m.view[k]) > 0.6) fail(`${tag}: the picture does not fill the video rectangle (${k}): ` + JSON.stringify([m.canvas, m.view]))
      if (clip === 'portrait' && !(m.view.w < sc.w - 20)) fail(`${tag}: the test needs a video narrower than the player box (${m.view.w} vs ${sc.w})`)
      if (n++ % 4 === 0 || wide) await p.screenshot({ path: `${out}/${tag.replace(/[ =]/g, '_')}.png` })
      console.log(`${tag}: ok (${L.cls.split(' ')[0]}, ${Math.round(L.w)}x${Math.round(L.h)} in ${Math.round(sc.w)}, video ${Math.round(m.view.w)}): ${L.text}`)
      await ctx.close()
    }
  } finally { await b.close() }
  console.log('detectlabel: ok')
})().catch((e) => { console.log('FAIL ' + e.message); process.exit(1) })
