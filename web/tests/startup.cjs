// Face detection's start-up: from the click on "turn on" to the first progress, with the models already on the device
// (a second visit: the first run warmed the browser's cache). Prints the log lines with their times, and the phases.
// Run: node tests/startup.cjs <url> <clip> [cpu throttle, default 1] [runs, default 2]
const { chromium } = require('playwright')
const F = require('./flow.cjs')
const [, , url, clip, thr = '1', runs = '2', waitMs = '0'] = process.argv
;(async () => {
  const b = await chromium.launch({ executablePath: process.env.CHROME || undefined, args: ['--enable-unsafe-webgpu'] })
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true, locale: 'he-IL' })
  const out = []
  for (let r = 0; r < Number(runs); r++) {
    const p = await ctx.newPage()
    const c = await ctx.newCDPSession(p)
    if (Number(thr) > 1) await c.send('Emulation.setCPUThrottlingRate', { rate: Number(thr) })
    const lines = []
    let t0 = 0
    p.on('console', (m) => { const x = m.text(); if (/ONIT/.test(x)) lines.push([Date.now() - t0, x]) })
    const reqs = []
    p.on('request', (q) => { if (/\/models\/.*\.onnx$|ort-wasm.*\.wasm$/.test(q.url())) reqs.push(q.url().split('/').pop()) })
    await p.goto(url)
    await F.openEditor(p, clip)
    await F.openFaces(p)
    if (Number(waitMs)) await p.waitForTimeout(Number(waitMs))
    t0 = Date.now()
    await p.click('.detect-faces')
    for (let i = 0; i < 2400 && !lines.some(([, x]) => /first frame detected/.test(x)); i++) await p.waitForTimeout(100)
    const first = lines.find(([, x]) => /first frame detected/.test(x))
    if (!first) throw new Error('no first frame')
    const tStrip = 0, tFirst = first[0]
    out.push({ reqs, run: r + 1, strip: tStrip, firstPercent: tFirst, lines: lines.filter(([, x]) => !/result/.test(x)).slice(0, 40) })
    await p.close()
  }
  for (const o of out) { console.log(`  requests: ${o.reqs.join(' ')}`); console.log(`run ${o.run}: click to first frame detected: ${o.firstPercent} ms`); for (const [t, x] of o.lines) console.log('  ', t, x) }
  await b.close()
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
