// The resampler (lib/resample.ts, the subtitles' sound to 16 kHz): pure, no browser (run in Node as it is).
//  - tones inside the band keep their level, tones above the new Nyquist vanish, chunks give the same samples as the whole.
// Run: node --experimental-strip-types tests/resample.cjs  (the unit shard)
const fail = (m) => { console.error('FAIL ' + m); process.exit(1) }
// (Node versions before 22.18 strip types only with the flag: run again with it.)
if (!process.features.typescript) { const r = require('child_process').spawnSync(process.execPath, ['--experimental-strip-types', '--no-warnings', __filename, ...process.argv.slice(2)], { stdio: 'inherit' }); process.exit(r.status === null ? 1 : r.status) }
;(async () => {
  const R = await import('../src/lib/resample.ts')
  // --- the resampler
  const sr = 44100
  const tone = (f, n) => Float32Array.from({ length: n }, (_, i) => Math.sin((2 * Math.PI * f * i) / sr))
  const rms = (x, a = 2000, b = x.length - 2000) => { let e = 0; for (let i = a; i < b; i++) e += x[i] * x[i]; return Math.sqrt(e / (b - a)) }
  for (const [f, lo, hi] of [[500, 0.69, 0.72], [4000, 0.69, 0.72], [6000, 0.6, 0.72], [9000, 0, 0.02], [12000, 0, 0.005], [15000, 0, 0.005]]) {
    const y = R.resample(tone(f, sr * 2), sr, 16000)
    const level = rms(y)
    if (y.length < 31990 || y.length > 32010) fail(`${f} Hz: ${y.length} samples for 2 s`)
    if (level < lo || level > hi) fail(`${f} Hz: level ${level.toFixed(4)} outside ${lo}..${hi}`)
  }
  const x = tone(1500, sr * 2)
  const whole = R.resample(x, sr, 16000)
  const rs = new R.Resampler(sr, 16000)
  const parts = []
  for (let i = 0; i < x.length; i += 997) parts.push(rs.push(x.subarray(i, i + 997)))
  parts.push(rs.end())
  const ch = new Float32Array(parts.reduce((a, p) => a + p.length, 0))
  let o = 0
  for (const p of parts) { ch.set(p, o); o += p.length }
  if (ch.length !== whole.length) fail(`chunked ${ch.length} samples, whole ${whole.length}`)
  for (let i = 0; i < ch.length; i++) if (Math.abs(ch[i] - whole[i]) > 1e-6) fail('chunked differs at ' + i)
  if (R.resample(x, 16000, 16000).length !== x.length) fail('16 kHz is passed through')
  const up = R.resample(tone(1000, 16000).map((v, i) => Math.sin((2 * Math.PI * 1000 * i) / 16000)), 16000, 16000)
  if (up.length !== 16000) fail('same rate keeps its length')
  const lowRate = R.resample(Float32Array.from({ length: 8000 }, (_, i) => Math.sin((2 * Math.PI * 1000 * i) / 8000)), 8000, 16000)
  if (Math.abs(lowRate.length - 16000) > 4 || Math.abs(rms(lowRate) - Math.SQRT1_2) > 0.02) fail('8 kHz up to 16 kHz: ' + lowRate.length + ' ' + rms(lowRate))
  // a rate that is NaN, infinite, 0 or negative is refused (it used to hang)
  for (const [a, b] of [[NaN, 16000], [0, 16000], [-44100, 16000], [Infinity, 16000], [44100, 0], [44100, NaN]]) {
    let threw = false
    try { new R.Resampler(a, b) } catch (e) { threw = e instanceof RangeError }
    if (!threw) fail(`rate ${a} -> ${b} should be refused`)
  }
  console.log('resample.cjs OK')
})().catch((e) => fail(String(e.stack || e)))
