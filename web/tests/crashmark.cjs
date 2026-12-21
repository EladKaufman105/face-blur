// The note a running analysis leaves (lib/crashmark.ts; pure, no browser): written, taken out at the end, read once after a killed page, and never trusted
// when it is broken. Run: node tests/crashmark.cjs
const { execFileSync } = require('child_process')
const script = `
globalThis.__CHANNEL__ = 'release'
const M = await import('./src/lib/crashmark.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const mem = () => { const d = new Map(); return { getItem: (k) => (d.has(k) ? d.get(k) : null), setItem: (k, v) => void d.set(k, String(v)), removeItem: (k) => void d.delete(k), d } }
let s = mem()
if (M.takeInterrupted(s) !== null) fail('nothing to take')
M.markAnalysis({ at: 1700000000000, mode: 'normal', mb: 180 }, s)
const n = M.takeInterrupted(s)
if (!n || n.at !== 1700000000000 || n.mode !== 'normal' || n.mb !== 180) fail('the note comes back')
if (M.takeInterrupted(s) !== null) fail('taken once')
// An analysis that ended leaves nothing.
M.markAnalysis({ at: 1, mode: 'fast', mb: 1 }, s)
M.clearAnalysis(s)
if (M.takeInterrupted(s) !== null) fail('cleared')
// Broken notes are not a message.
for (const bad of ['{', 'null', '[]', '{"at":"x"}', '{"at":null}', '']) {
  s = mem(); s.setItem('onit.analysis.running', bad)
  if (M.takeInterrupted(s) !== null) fail('a broken note is nothing: ' + JSON.stringify(bad))
  if (s.d.size !== 0) fail('a broken note is taken out too: ' + JSON.stringify(bad))
}
// A note with odd fields keeps the shape.
s = mem(); s.setItem('onit.analysis.running', JSON.stringify({ at: 5, mode: 'x'.repeat(100), mb: 'big' }))
const o = M.takeInterrupted(s)
if (!o || o.mode.length > 20 || o.mb !== 0) fail('odd fields cleaned')
// The faces' note and the subtitles' note are separate: one never overwrites or clears the other, and the one that was running is the one told.
s = mem()
M.markAnalysis({ at: 10, mode: 'normal', mb: 5 }, s)
M.markAnalysis({ at: 20, mode: 'speech', mb: 5 }, s)
M.clearAnalysis(s, 'speech')
let both = M.takeInterrupted(s)
if (!both || both.mode !== 'normal' || both.at !== 10) fail('the subtitles ended: the detection note stays')
s = mem()
M.markAnalysis({ at: 20, mode: 'speech', mb: 5 }, s)
M.clearAnalysis(s)
const sp = M.takeInterrupted(s)
if (!sp || sp.mode !== 'speech') fail('a faces clear leaves the subtitles note, and a kill under subtitles is told as subtitles')
if (M.takeInterrupted(s) !== null) fail('both taken out')
// A note is cleared only by the run it belongs to (its start time): a run that took the line since keeps its own.
s = mem()
M.markAnalysis({ at: 30, mode: 'fast', mb: 1 }, s)
M.clearAnalysisIf(10, s)
if (!M.takeInterrupted(s)) fail('a clear of another run leaves the note')
M.markAnalysis({ at: 30, mode: 'fast', mb: 1 }, s)
M.clearAnalysisIf(30, s)
if (M.takeInterrupted(s) !== null) fail('its own clear takes it out')
// No storage (a private window), or a storage that throws: never an error, never a message.
M.markAnalysis({ at: 1, mode: 'normal', mb: 1 }, null)
M.clearAnalysis(null)
if (M.takeInterrupted(null) !== null) fail('no storage')
const bad = { getItem() { throw new Error('denied') }, setItem() { throw new Error('denied') }, removeItem() { throw new Error('denied') } }
M.markAnalysis({ at: 1, mode: 'normal', mb: 1 }, bad); M.clearAnalysis(bad)
if (M.takeInterrupted(bad) !== null) fail('a storage that throws')
console.log(JSON.stringify({ ok: true }))
`
const out = execFileSync('node', ['--input-type=module', '-e', script], { cwd: require('path').join(__dirname, '..'), encoding: 'utf8' })
const r = JSON.parse(out.trim().split('\n').pop())
if (r.fail) { console.log('FAIL', r.fail); process.exit(1) }
console.log('crashmark ok')
