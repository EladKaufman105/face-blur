// The subtitle guards (lib/subguard.ts) and the resampler (lib/resample.ts): pure, no browser (run in Node as they are).
//  - loops are cut (a word more than 3 times in a row, a phrase of 2 to 8 words more than four times), real repeats are kept;
//  - a stuck window and the stock lines Whisper makes up for silence are dropped, a normal Hebrew / English / Arabic sentence never is;
//  - the owner's 15 s Hebrew clip (a phone's small model's output) is cleaned of its repetition;
//  - the resampler: tones inside the band keep their level, tones above the new Nyquist vanish, chunks give the same samples as the whole.
// Run: node --experimental-strip-types tests/subguard.cjs  (the unit shard)
const fail = (m) => { console.error('FAIL ' + m); process.exit(1) }
// (Node versions before 22.18 strip types only with the flag: run again with it.)
if (!process.features.typescript) { const r = require('child_process').spawnSync(process.execPath, ['--experimental-strip-types', '--no-warnings', __filename, ...process.argv.slice(2)], { stdio: 'inherit' }); process.exit(r.status === null ? 1 : r.status) }
;(async () => {
  const G = await import('../src/lib/subguard.ts')
  const R = await import('../src/lib/resample.ts')
  const W = (s, step = 0.4) => s.split(/\s+/).filter(Boolean).map((text, i) => ({ text: ' ' + text, start: i * step, end: i * step + step * 0.8 }))
  const T = (ws) => ws.map((w) => w.text.trim()).join(' ')

  // --- loops
  const eq = (name, got, want) => { if (got !== want) fail(`${name}: "${got}" != "${want}"`) }
  eq('a run of one word', T(G.collapseLoops(W('נאמצת נאמצת נאמצת נאמצת נאמצת נאמצת'))), 'נאמצת נאמצת נאמצת')
  eq('three of a word are real speech', T(G.collapseLoops(W('כן כן כן בסדר'))), 'כן כן כן בסדר')
  eq('a phrase of 3 words 6 times', T(G.collapseLoops(W('שלום לכולם היום שלום לכולם היום שלום לכולם היום שלום לכולם היום שלום לכולם היום שלום לכולם היום'))), 'שלום לכולם היום שלום לכולם היום שלום לכולם היום שלום לכולם היום')
  const chorus = 'we will we will rock you we will we will rock you we will we will rock you we will we will rock you'
  eq('a chant four times is real', T(G.collapseLoops(W(chorus))), chorus)
  eq('twice is kept', T(G.collapseLoops(W('אני בא אני בא ואז הלכתי'))), 'אני בא אני בא ואז הלכתי')
  eq('final letters and punctuation compare equal', T(G.collapseLoops(W('תודה, תודה. תודה! תודה תודה'))), 'תודה, תודה. תודה!')
  eq('a loop in the middle keeps what is around it', T(G.collapseLoops(W('אמרתי לו ככה ככה ככה ככה ככה והוא הלך'))), 'אמרתי לו ככה ככה ככה והוא הלך')
  // times stay those of the first copies
  const c = G.collapseLoops(W('א ב א ב א ב א ב א ב א ב', 1))
  if (c.length !== 8 || c[7].start !== 7) fail('the kept copies keep their own times: ' + JSON.stringify(c))

  // --- windows
  const verdict = (s, sec, step) => G.judge(W(s, step), sec)
  eq('a sentence is ok', verdict('שלום קוראים לי אבי ואני גר בתל אביב היום מזג האוויר יפה מאוד בישראל', 15, 1), 'ok')
  eq('English is ok', verdict('And so my fellow Americans ask not what your country can do for you ask what you can do for your country', 12, 1), 'ok')
  eq('Arabic is ok', verdict('مرحبا بكم في هذا الفيديو اليوم سنتحدث عن موضوع مهم جدا للجميع', 12, 1), 'ok')
  eq('a stuck window', verdict('תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה', 30, 3), 'loop')
  eq('a stock line', verdict('כתוביות על ידי צוות', 30, 1), 'stock')
  eq('a credit needs its credit', verdict('כתוביות זה דבר חשוב לסרטונים', 8, 1), 'ok')
  eq('subtitles in a sentence', verdict('subtitles by default are on in this app', 8, 1), 'stock')
  eq('thanks for watching', verdict('Thanks for watching!', 30, 1), 'stock')
  eq('thanks for watching inside a sentence is speech', verdict('Thanks for watching my friend, let us go and eat now', 10, 1), 'ok')
  eq('too fast to be speech', verdict(Array.from({ length: 80 }, (_, i) => 'מילה' + i).join(' '), 10, 0.1), 'fast')
  eq('empty is ok', G.judge([], 30), 'ok')
  const g = G.guardWords(W('תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה'), 30, () => true)
  if (g.words.length !== 0) fail('a stuck window is dropped: ' + T(g.words))
  const g2 = G.guardWords(W('נתתי לו את הספר ואז הוא אמר תודה תודה תודה תודה תודה תודה ואז הלכתי הביתה'), 30)
  if (!T(g2.words).includes('נתתי לו את הספר') || T(g2.words).split('תודה').length - 1 > 3) fail('a loop inside speech is cut, the speech kept: ' + JSON.stringify(g2))

  // --- the round-1 review's repros: a guard never drops real speech
  const real = 'שלום לכולם היום אני רוצה לספר לכם על הטיול שעשינו בצפון עם המשפחה היה ממש כיף ראינו נוף מדהים ואכלנו ארוחה טובה במסעדה קטנה ליד הכנרת ואחר כך חזרנו הביתה מאוחר בלילה'.split(' ')
  for (const [n, loopWords, reps] of [[33, 'תודה', 100], [33, 'אני לא יודע', 40], [20, 'תודה', 60], [33, 'וזהו', 150], [33, 'אז אז', 60]]) {
    const ws = []
    for (let i = 0; i < n; i++) ws.push({ text: ' ' + real[i % real.length], start: i * 0.45, end: i * 0.45 + 0.4 })
    for (let r = 0; r < reps; r++) for (const w of loopWords.split(' ')) ws.push({ text: ' ' + w, start: Math.min(29.9, 15 + ws.length * 0.01), end: Math.min(29.9, 15 + ws.length * 0.01 + 0.01) })
    const o = G.guardWords(ws, 30)
    if (o.words.length < n || T(o.words.slice(0, n)) !== T(ws.slice(0, n))) fail(`real ${n} + "${loopWords}" x${reps}: the real speech was lost (${o.words.length} kept)`)
    if (o.words.length > n + 12) fail(`real ${n} + "${loopWords}" x${reps}: the loop stayed (${o.words.length} kept)`)
    if (!(o.cutAt >= 0)) fail('the loop start is told')
  }
  const pure = G.guardWords(W('תודה '.repeat(100), 0.3), 30)
  if (pure.words.length !== 0) fail('a window that is only a loop is dropped: ' + pure.words.length)
  // A stock line goes only where the sound is quiet; the sentences that begin like one are speech everywhere.
  for (const [s, sec] of [
    ['לא לשכוח לעשות לייק ולהירשם לערוץ, ועכשיו בואו נעבור לנושא של היום: איך מכינים שקשוקה טובה בבית עם עגבניות טריות ופלפל חריף', 30],
    ['כתוביות זה דבר חשוב לסרטונים', 8], ['כתוביות בעברית עוזרות לאנשים לראות את הסרטון בלי קול', 8],
    ['ترجمة القرآن الكريم إلى اللغة العبرية مشروع كبير', 8], ['תרגום וכתוביות של הסרט הזה', 8], ['subtitles are on by default', 8],
    ['תודה שצפיתם', 3], ['Thank you for watching', 4], ['תודה רבה על הצפייה', 4],
  ]) {
    const ws = W(s, sec / s.split(' ').length)
    if (G.guardWords(ws, sec).words.length !== ws.length) fail('text alone dropped real speech: ' + s)
    if (G.guardWords(ws, sec, () => false).words.length !== ws.length) fail('a loud window lost: ' + s)
  }
  for (const s of ['ترجمة نانسي قنقر', 'Subtitles by the Amara.org community', 'כתוביות על ידי הקהילה של Amara.org', 'תודה שצפיתם', 'Thanks for watching!']) {
    const ws = W(s, 1)
    if (G.guardWords(ws, 8, () => true).words.length !== 0) fail('a stock line over silence is kept: ' + s)
    if (G.guardWords(ws, 8, () => false).words.length !== ws.length) fail('a stock line over sound is dropped: ' + s)
  }
  // fast: kept, the verdict says so
  const fastWs = W(Array.from({ length: 240 }, (_, i) => 'מילה' + i).join(' '), 0.125)
  const fg = G.guardWords(fastWs, 30)
  if (fg.verdict !== 'fast' || fg.words.length !== 240) fail('a fast window keeps its words: ' + fg.words.length)

  // --- the owner's clip: a phone's small model on 15 s of Hebrew (the text he reported), with the repetition such a model adds
  // His text as he wrote it has no loop: near-gibberish that is not repeated to the letter is the model's limit, and no guard may rewrite it.
  const reported = 'יאללה יחנשתי בנהל פאק נאמציה נאמצת'
  const rg = G.guardWords(W(reported, 2), 15)
  console.log('the reported text: "' + reported + '" -> "' + T(rg.words) + '" [' + rg.verdict + '] (unchanged: not a loop, the model\'s limit)')
  if (T(rg.words) !== reported) fail('the reported text was changed')
  // The same model stuck on the end of the clip (what a small model does on music or breath): the loop is cut.
  const stuck = reported + ' נאמצת נאמצת נאמצת נאמצת נאמצת נאמצת נאמצת'
  const og = G.guardWords(W(stuck, 0.8), 15)
  console.log('stuck: "' + stuck + '" -> "' + T(og.words) + '" [' + og.verdict + ']')
  if (T(og.words).split('נאמצת').length - 1 > 4) fail('the stuck clip still loops')

  // false positives: 200 normal sentences of 6 to 14 words from a fixed vocabulary, none may be changed
  let seed = 7
  const rnd = () => (seed = (seed * 1664525 + 1013904223) % 4294967296) / 4294967296
  const vocab = 'אני אתה הוא היא אנחנו הלכתי הביתה לבית הספר אמר שלום לכולם היום מזג האוויר יפה מאוד בישראל ירושלים תל אביב ספר חדש גדול קטן אוכל שותה קורא כותב אמא אבא ילד ילדה מים לחם כן לא אולי תמיד אף פעם בסדר טוב רע'.split(' ')
  let changed = 0
  for (let i = 0; i < 200; i++) {
    const n = 6 + Math.floor(rnd() * 9)
    const words = Array.from({ length: n }, () => vocab[Math.floor(rnd() * vocab.length)])
    const ws = W(words.join(' '), 0.5)
    const r = G.guardWords(ws, n * 0.5 + 2)
    if (T(r.words) !== T(ws) && !/(\S+) \1 \1 \1/.test(words.join(' '))) changed++
  }
  if (changed > 0) fail(changed + ' of 200 normal sentences were changed')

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
  console.log('subguard.cjs OK')
})().catch((e) => fail(String(e.stack || e)))
