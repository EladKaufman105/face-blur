// Every face is still blurred when the faces are grouped by the detection itself (docs/face-reid.md): the real pipeline on stress_cuts (the
// same people seen in several stretches), exported once with the grouping turned off and once with it on (never asked: on). The grouped
// export is the same video as the ungrouped one (the biggest 12 px block differs by under 4 of 255: only encoder noise), and it is
// blurred against the clip as it is (a face's blocks differ by over 15), the pixel check of editorfirst.cjs; the faces came in grouped.
// Run: node tests/reidexport.cjs <url> <out dir> <stress_cuts.mp4>
const R = require('./reidflow.cjs')
const fs = require('fs')
const [, , url, out, stress] = process.argv
const { chromium, open, state, reidLine, exportTo, maxBlockDiff } = R(url, out)

;(async () => {
  fs.mkdirSync(out, { recursive: true })
  const b = await chromium.launch()
  try {
    const pin = 'yunet:1,side:640,rate:8,reid:1'
    const off = await open(b, stress, pin, { choice: 'off' })
    const sOff = await state(off.p)
    const offFile = await exportTo(off.p, 'off.mp4')
    await off.p.context().close()
    const ex = await open(b, stress, pin)
    if (!reidLine(ex.logs)) throw new Error('the export test: no grouping')
    const sOn = await state(ex.p)
    if (sOn.tiles.length >= sOff.tiles.length) throw new Error('not grouped: ' + sOn.tiles.length + ' of ' + sOff.tiles.length)
    const onFile = await exportTo(ex.p, 'on.mp4')
    const ts = [1, 4, 7, 10, 13]
    const same = maxBlockDiff(offFile, onFile, ts)
    const blurred = maxBlockDiff(stress, onFile, ts)
    console.log('export: grouped vs grouping off, most', same.toFixed(2), '; grouped vs the clip, most', blurred.toFixed(1))
    if (same > 4) throw new Error('the export with grouping differs from the one without: ' + same)
    if (blurred < 15) throw new Error('the faces are not blurred in the export: ' + blurred)
    await ex.p.context().close()

    console.log('reidexport: ok')
  } finally {
    await b.close()
  }
})().catch((e) => { console.error('FAIL', e.message); process.exit(1) })
