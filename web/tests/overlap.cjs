// Detections that overlap give the same boxes. On the GPU the analysis runs a second detection (its frame copies and decoding) while the first one's model run is on the GPU;
// the model's runs still go one at a time, in order, and each detection has its own scratch canvases. This test pins one detector on the CPU session (the page's ?workers=1, no
// pacing: ?detect=...,rate:6) and runs the same clip with one detection at a time (pipe:1) and two at once (pipe:2: the CPU session gets short pauses around each run, as the GPU's wait
// gives the event loop turns, so the next frame's detection really starts in between). The final boxes of every frame (dump:1) and the result line (detections, faces, tracks, the size
// and the rate the frames really covered) are equal, and two detections were really in flight in the second run (the frames line says "most in flight 2"), none in the first.
// Run: node tests/overlap.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv

async function run(b, pipe) {
  const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'en-US' })).newPage()
  const logs = []
  p.on('console', (m) => logs.push(m.text()))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  await p.goto(url + (url.includes('?') ? '&' : '?') + `workers=1&detect=dump:1,rate:6,pipe:${pipe}`)
  await p.setInputFiles('.hero input[type=file]', video)
  await p.waitForSelector('.ready')
  await p.click('.blur-faces')
  await p.waitForSelector('.editor, .no-faces, .card.error', { timeout: 900000 })
  const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent).catch(() => null)
  await p.context().close()
  if (err) throw new Error(`pipe:${pipe}: analysis: ${err}`)
  const bad = logs.filter((l) => l.startsWith('[pageerror]'))
  if (bad.length) throw new Error(`pipe:${pipe}: ${bad.join('\n')}`)
  const dump = logs.find((l) => /analyze: dump /.test(l))
  const result = logs.find((l) => /analyze: result /.test(l))
  const frames = /most in flight (\d+)/.exec(logs.find((l) => /analyze: frames /.test(l)) ?? '')
  if (!dump || !result || !frames) throw new Error(`pipe:${pipe}: no dump, result or frames line:\n${logs.filter((l) => /ONIT/.test(l)).join('\n')}`)
  return { dump: dump.replace(/.*dump /, ''), result: result.replace(/.*result /, ''), most: Number(frames[1]) }
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const one = await run(b, 1)
    const two = await run(b, 2)
    fs.writeFileSync(`${out}/overlap.json`, JSON.stringify({ one, two }))
    if (one.most !== 0) throw new Error(`pipe:1 had ${one.most} detections in flight`)
    if (two.most < 2) throw new Error(`pipe:2 never had two detections in flight (${two.most}): the test proves nothing`)
    if (one.dump !== two.dump) throw new Error('the boxes differ between one detection at a time and two at once')
    if (one.result !== two.result) throw new Error(`the result lines differ:\n${one.result}\n${two.result}`)
    if (!/faces [1-9]/.test(one.result)) throw new Error(`no faces found, the test proves nothing: ${one.result}`)
    console.log(`overlap: ok, the same boxes with one and two detections in flight (${two.result.split(';')[0]})`)
  } finally {
    await b.close()
  }
})().catch((e) => { console.error(e); process.exit(1) })
