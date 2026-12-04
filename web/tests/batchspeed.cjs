// The batch's time estimate knows each detection mode's own speed (pure, no browser): Extended is several times slower than Normal on the CPU, so a device that has only run Normal
// must not be learned from as if it were Extended, and a mode that has run is estimated from its own measures.
// Run: node tests/batchspeed.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const B = await import('./src/lib/batchspeed.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const near = (a, b, e = 1e-9) => Math.abs(a - b) <= e
if (B.detModeOf({ sensitive: true, fast: true, selfie: true }) !== 'extended' || B.detModeOf({ sensitive: false, fast: true, selfie: true }) !== 'fast' || B.detModeOf({ sensitive: false, fast: false, selfie: true }) !== 'selfie' || B.detModeOf({ sensitive: false, fast: false, selfie: false }) !== 'normal') fail('the mode')
const base = { analysis: 1.2, render: 0.7, subs: 0.8 }
// A mode that has not run is estimated from the general speeds, as before.
if (JSON.stringify(B.speedsFor(base, 'extended')) !== JSON.stringify({ analysis: 1.2, render: 0.7 })) fail('an unseen mode uses the general speeds')
// Normal runs at 1.0 (render 0.5), then Extended at 6.0 (render 0.1): each has its own.
let sp = B.learnSpeeds(base, { analysis: 1.0, render: 0.5, subs: 0 }, 'normal')
if (!near(sp.analysis, 1.1) || !near(sp.render, 0.6) || !near(sp.subs, 0.8)) fail('the general speeds move halfway: ' + JSON.stringify(sp))
if (!near(B.speedsFor(sp, 'normal').analysis, 1.0) || !near(B.speedsFor(sp, 'normal').render, 0.5)) fail('normal takes its first measure as it is: ' + JSON.stringify(sp))
sp = B.learnSpeeds(sp, { analysis: 6.0, render: 0.1, subs: 0 }, 'extended')
if (!near(B.speedsFor(sp, 'extended').analysis, 6.0) || !near(B.speedsFor(sp, 'extended').render, 0.1)) fail('extended has its own: ' + JSON.stringify(sp))
if (!near(B.speedsFor(sp, 'normal').analysis, 1.0)) fail('extended moved normal: ' + JSON.stringify(sp))
// A second Extended video moves its speed halfway.
sp = B.learnSpeeds(sp, { analysis: 4.0, render: 0.1, subs: 0 }, 'extended')
if (!near(B.speedsFor(sp, 'extended').analysis, 5.0)) fail('the second measure: ' + JSON.stringify(sp))
// Nothing measured (no faces searched, NaN, 0): nothing changes.
const same = B.learnSpeeds(sp, { analysis: 0, render: NaN, subs: 0 }, 'fast')
if (JSON.stringify(same) !== JSON.stringify(sp)) fail('a measure that is not a number changed the speeds: ' + JSON.stringify(same))
// Speeds saved before the modes were kept (no byMode) still read.
if (B.speedsFor({ analysis: 2, render: 1, subs: 1 }, 'extended').analysis !== 2) fail('old speeds')
if (B.speedsFor({ ...base, byMode: { extended: { analysis: NaN, render: -1 } } }, 'extended').analysis !== 1.2) fail('a bad saved mode speed is used')
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('batchspeed: ok')
