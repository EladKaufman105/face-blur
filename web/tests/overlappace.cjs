// The pace with detections that overlap (no ?detect= tune, so the pace runs as on a phone). A detection's time for the pace is its own busy time (its synchronous stretches and its own
// model runs), never its wall time: with two in flight the wall time also holds the wait for the other's model run and for the thread while the other's copies and decoding ran, which would
// read as a slower device and lower the rate or the size. The same clip is analysed with one detection at a time (?pipe=1) and two (?pipe=2, here on the CPU session with short pauses around each
// run, as a GPU's wait gives the event loop turns): the detection time the pace saw is no longer than with one at a time (up to noise), the rate and the size it settled on are no lower, and the
// overlap lasted through the clip: most detections started with another in flight, also in the second half (a speed check that drained the flights after its decision would end it).
// The hook (?pipe=N) puts short pauses inside every model run's timed window in both runs, as a GPU's wait gives the event loop turns, so with two in flight the other detection's real synchronous
// work (copies, decoding, the loop's cut checks and previews) lands inside the window and must be left out (FaceDetector.foreignMs). The pace never decides with a detection in flight.
// On this CPU session the pace settles at its floor in both runs, so the size and rate checks are weak here; the detection time the pace saw (the avg) is the check that can fail.
// Run: node tests/overlappace.cjs <url> <video> <out dir>
const { chromium } = require('playwright')
require('./langpatch.cjs')
const fs = require('fs')
const [, , url, video, out] = process.argv

async function run(b, pipe) {
  const p = await (await b.newContext({ viewport: { width: 1366, height: 860 }, locale: 'en-US' })).newPage()
  const logs = []
  p.on('console', (m) => logs.push(m.text()))
  p.on('pageerror', (e) => logs.push(`[pageerror] ${e.message}`))
  await p.goto(url + (url.includes('?') ? '&' : '?') + `workers=1&pipe=${pipe}`)
  await p.setInputFiles('.hero input[type=file]', video)
  await p.waitForSelector('.ready')
  await p.click('.blur-faces')
  await p.waitForSelector('.editor, .no-faces, .card.error', { timeout: 900000 })
  const err = await p.evaluate(() => document.querySelector('.card.error')?.textContent).catch(() => null)
  await p.context().close()
  if (err) throw new Error(`pipe=${pipe}: analysis: ${err}`)
  const bad = logs.filter((l) => l.startsWith('[pageerror]'))
  if (bad.length) throw new Error(`pipe=${pipe}: ${bad.join('\n')}`)
  const line = logs.find((l) => /analyze: frames /.test(l)) ?? ''
  const m = /detections (\d+), detect avg (\d+) ms.*most in flight (\d+) \((\d+) of (\d+) started with another in flight, (\d+) pace decisions with another in flight, (\d+) ms of others.*side (\d+), rate ([\d.]+)/.exec(line)
  if (!m) throw new Error(`pipe=${pipe}: no frames line:\n${logs.filter((l) => /ONIT/.test(l)).join('\n')}`)
  return { detections: +m[1], avg: +m[2], most: +m[3], overlapped: +m[4], started: +m[5], late: +m[6], left: +m[7], side: +m[8], rate: +m[9] }
}

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const one = await run(b, 1)
    const two = await run(b, 2)
    fs.writeFileSync(`${out}/overlappace.json`, JSON.stringify({ one, two }))
    console.log(JSON.stringify({ one, two }))
    if (two.most < 2 || two.overlapped < 0.5 * two.started) throw new Error(`the overlap did not last: ${two.overlapped} of ${two.started} detections started with another in flight`)
    if (two.left < 100 || one.left !== 0) throw new Error(`others' work left out of model runs: ${two.left} ms with two in flight (it must be some), ${one.left} ms with one (none)`)
    if (two.late !== 0) throw new Error(`${two.late} pace decisions were made with another detection in flight (a result must never come a detection late)`)
    if (two.avg > one.avg * 1.1 + 15) throw new Error(`the pace saw ${two.avg} ms a detection with two in flight, ${one.avg} ms with one`)
    if (two.side < one.side) throw new Error(`the pace settled on a smaller frame with two in flight (${two.side} px against ${one.side})`)
    if (two.rate < one.rate * 0.85) throw new Error(`the pace settled on a lower rate with two in flight (${two.rate} against ${one.rate} a second)`)
    console.log('overlappace: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error(e); process.exit(1) })
