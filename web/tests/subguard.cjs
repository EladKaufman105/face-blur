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
  const verdict = (s, sec, step, ev) => G.judge(W(s, step), sec, ev)
  eq('a sentence is ok', verdict('שלום קוראים לי אבי ואני גר בתל אביב היום מזג האוויר יפה מאוד בישראל', 15, 1), 'ok')
  eq('English is ok', verdict('And so my fellow Americans ask not what your country can do for you ask what you can do for your country', 12, 1), 'ok')
  eq('Arabic is ok', verdict('مرحبا بكم في هذا الفيديو اليوم سنتحدث عن موضوع مهم جدا للجميع', 12, 1), 'ok')
  eq('a stuck window, text alone: speech', verdict('תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה', 30, 3), 'ok')
  eq('a stuck window that hit the cap', verdict('תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה', 30, 3, { capped: true }), 'loop')
  eq('a stock line', verdict('כתוביות על ידי צוות', 30, 1), 'stock')
  eq('a credit needs its credit', verdict('כתוביות זה דבר חשוב לסרטונים', 8, 1), 'ok')
  eq('subtitles in a sentence', verdict('subtitles by default are on in this app', 8, 1), 'ok')
  eq('a credit with a name', verdict('Subtitles by John Smith', 8, 1), 'stock')
  eq('thanks for watching', verdict('Thanks for watching!', 30, 1), 'stock')
  eq('thanks for watching inside a sentence is speech', verdict('Thanks for watching my friend, let us go and eat now', 10, 1), 'ok')
  eq('too fast to be speech', verdict(Array.from({ length: 80 }, (_, i) => 'מילה' + i).join(' '), 10, 0.1), 'fast')
  eq('empty is ok', G.judge([], 30), 'ok')
  const g = G.guardWords(W('תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה תודה רבה'), 30, { capped: true })
  if (g.words.length !== 0) fail('a stuck window is dropped: ' + T(g.words))
  const sp = 'נתתי לו את הספר ואז הוא אמר תודה תודה תודה תודה תודה תודה ואז הלכתי הביתה'
  const g1 = G.guardWords(W(sp), 30)
  if (T(g1.words) !== sp) fail('a repeat with no evidence is real speech and stays: ' + T(g1.words))
  const g2 = G.guardWords(W(sp), 30, { isQuiet: (a, b) => a >= 2.7 && b <= 5.3 })
  if (!T(g2.words).includes('נתתי לו את הספר') || !T(g2.words).includes('הלכתי הביתה') || T(g2.words).split('תודה').length - 1 > 3) fail('a loop over quiet sound is cut, the speech kept: ' + JSON.stringify(g2))

  // --- the round-1 review's repros: a guard never drops real speech
  const real = 'שלום לכולם היום אני רוצה לספר לכם על הטיול שעשינו בצפון עם המשפחה היה ממש כיף ראינו נוף מדהים ואכלנו ארוחה טובה במסעדה קטנה ליד הכנרת ואחר כך חזרנו הביתה מאוחר בלילה'.split(' ')
  for (const [n, loopWords, reps] of [[33, 'תודה', 100], [33, 'אני לא יודע', 40], [20, 'תודה', 60], [33, 'וזהו', 150], [33, 'אז אז', 60]]) {
    const ws = []
    for (let i = 0; i < n; i++) ws.push({ text: ' ' + real[i % real.length], start: i * 0.45, end: i * 0.45 + 0.4 })
    for (let r = 0; r < reps; r++) for (const w of loopWords.split(' ')) ws.push({ text: ' ' + w, start: Math.min(29.9, 15 + ws.length * 0.01), end: Math.min(29.9, 15 + ws.length * 0.01 + 0.01) })
    const o = G.guardWords(ws, 30, { capped: true })
    if (o.words.length < n || T(o.words.slice(0, n)) !== T(ws.slice(0, n))) fail(`real ${n} + "${loopWords}" x${reps}: the real speech was lost (${o.words.length} kept)`)
    if (o.words.length > n + 12) fail(`real ${n} + "${loopWords}" x${reps}: the loop stayed (${o.words.length} kept)`)
    if (!(o.tailAt >= 0)) fail('the loop start is told')
  }
  const pure = G.guardWords(W('תודה '.repeat(100), 0.3), 30, { capped: true })
  if (pure.words.length !== 0) fail('a window that is only a loop is dropped: ' + pure.words.length)
  // A stock line goes only where the sound is quiet; the sentences that begin like one are speech everywhere.
  for (const [s, sec] of [
    ['לא לשכוח לעשות לייק ולהירשם לערוץ, ועכשיו בואו נעבור לנושא של היום: איך מכינים שקשוקה טובה בבית עם עגבניות טריות ופלפל חריף', 30],
    ['כתוביות זה דבר חשוב לסרטונים', 8], ['כתוביות בעברית עוזרות לאנשים לראות את הסרטון בלי קול', 8],
    ['ترجمة القرآن الكريم إلى اللغة العبرية مشروع كبير', 8], ['תרגום וכתוביות של הסרט הזה', 8], ['subtitles are on by default', 8], ['subtitles by default are on in this app', 8],
    ['תודה שצפיתם', 3], ['Thank you for watching', 4], ['תודה רבה על הצפייה', 4],
  ]) {
    const ws = W(s, sec / s.split(' ').length)
    if (G.guardWords(ws, sec).words.length !== ws.length) fail('text alone dropped real speech: ' + s)
    if (G.guardWords(ws, sec, { isQuiet: () => false }).words.length !== ws.length) fail('a loud window lost: ' + s)
  }
  for (const s of ['ترجمة نانسي قنقر', 'Subtitles by the Amara.org community', 'כתוביות על ידי הקהילה של Amara.org', 'תודה שצפיתם', 'Thanks for watching!']) {
    const ws = W(s, 1)
    if (G.guardWords(ws, 8, { isQuiet: () => true }).words.length !== 0) fail('a stock line over silence is kept: ' + s)
    if (G.guardWords(ws, 8, { isQuiet: () => false }).words.length !== ws.length) fail('a stock line over sound is dropped: ' + s)
  }
  // fast: kept, the verdict says so
  const fastWs = W(Array.from({ length: 240 }, (_, i) => 'מילה' + i).join(' '), 0.125)
  const fg = G.guardWords(fastWs, 30)
  if (fg.verdict !== 'fast' || fg.words.length !== 240) fail('a fast window keeps its words: ' + fg.words.length)

  // --- round 2: the worker's decisions (planWindow) on a window that hit the token cap, and real repeated speech (songs, chants)
  const seq = (s, t0, step) => s.split(' ').map((text, i) => ({ text: ' ' + text, start: t0 + i * step, end: t0 + i * step + step * 0.8 }))
  const speech = 'שלום לכולם היום אני רוצה לספר לכם על הטיול שעשינו בצפון עם המשפחה היה ממש כיף ראינו נוף מדהים ואכלנו ארוחה טובה'
  const plan = (ws, ev = { capped: true }, n = 0) => G.planWindow(ws, 30, ev, n)
  // A: a real "לא לא לא לא" at 1 s, speech, then a tail loop to the cap: the early repeat is not the loop's start; nothing real is lost
  const A = [...seq('לא לא לא לא', 1, 0.3), ...seq(speech, 3, 0.4), ...seq(Array(80).fill('תודה').join(' '), 12, 0.2)]
  const pa = plan(A)
  if (pa.restartAt === null || Math.abs(pa.restartAt - 11.85) > 0.01) fail('A: restart at the tail loop (11.85): ' + pa.restartAt)
  if (T(pa.keep) !== 'לא לא לא לא ' + speech) fail('A: the real words are kept: ' + T(pa.keep))
  // B: the restarted window begins with the real "לא לא לא לא" at 0.15 s, and ends in a loop
  const B = [...seq('לא לא לא לא', 0.15, 0.3), ...seq(speech, 2, 0.4), ...seq(Array(80).fill('תודה').join(' '), 11, 0.2)]
  const pb = plan(B)
  if (T(pb.keep) !== 'לא לא לא לא ' + speech || pb.restartAt === null || pb.restartAt < 10) fail('B: ' + JSON.stringify(pb))
  // C: 3 real words, then a loop from 2.4 s to the cap: it decodes again from there (the rest of the window is heard), and after 3 such restarts it moves on and keeps all there is
  const C = [...seq('אני רוצה לספר', 0.2, 0.6), ...seq(Array(120).fill('לכם').join(' '), 2.4, 0.2)]
  const pc = plan(C)
  if (T(pc.keep) !== 'אני רוצה לספר' || pc.restartAt === null || Math.abs(pc.restartAt - 2.25) > 0.01) fail('C: ' + JSON.stringify(pc))
  const pc3 = plan(C, { capped: true }, 3)
  if (pc3.restartAt !== null || pc3.keep.length < 3) fail('C: after 3 restarts it moves on, keeping its words: ' + JSON.stringify(pc3).slice(0, 200))
  // D: English
  const D = [...seq('no no no no', 0.5, 0.3), ...seq('I told you already that I am not going to the party tonight because I have work tomorrow morning', 2, 0.4), ...seq(Array(80).fill('okay').join(' '), 12, 0.2)]
  const pd = plan(D)
  if (!T(pd.keep).startsWith('no no no no I told you') || !T(pd.keep).endsWith('tomorrow morning') || pd.restartAt === null) fail('D: ' + JSON.stringify(pd).slice(0, 200))
  // not capped: the window ended by itself, so nothing is restarted and nothing filtered
  const pn = plan(A, { capped: false })
  if (pn.restartAt !== null || pn.keep.length < A.length - 80 + 3) fail('no cap, no restart: ' + pn.keep.length)
  // a capped window of real speech (no loop): restarted at its cut-off word, which is not kept
  const fastSp = seq(Array.from({ length: 100 }, (_, i) => 'מילה' + i).join(' '), 0, 0.28)
  const pf = G.planWindow(fastSp, 30, { capped: true }, 0)
  if (pf.restartAt === null || pf.keep.length !== 99) fail('a cap in real speech restarts at the last word: ' + JSON.stringify([pf.restartAt, pf.keep.length]))
  // 2 real words and a proven loop to the cap: the 2 words are kept (and a restart there)
  const two = [...seq('אני חושב', 0, 0.5), ...seq('תודה '.repeat(80).trim(), 2, 0.3)]
  const p2 = plan(two)
  if (T(p2.keep) !== 'אני חושב') fail('2 real words before a capped loop: ' + T(p2.keep))
  // songs, chants, calls: real repeated speech is never cut or dropped on its text (at the pace of a person)
  for (const [s0, sec, step] of [
    ['na na na na na na na na hey hey hey goodbye '.repeat(4).trim(), 30, 0.45], ['עם ישראל חי '.repeat(8).trim(), 15, 0.55],
    ['עם ישראל חי '.repeat(6) + 'אלפים הגיעו הערב לכיכר כדי להביע תמיכה בחיילים ובמשפחות', 20, 0.5], ['left right '.repeat(8).trim(), 10, 0.5],
    ['يلا '.repeat(6) + 'نروح على البيت الآن قبل ما يتأخر الوقت', 10, 0.4], ['Hallelujah Hallelujah Hallelujah Hallelujah', 12, 2],
    ['לה לה לה לה לה לה איזה יום יפה '.repeat(3).trim(), 20, 0.5], ['no no no no no I said I do not want it', 6, 0.4],
  ]) {
    const ws = seq(s0, 0, step)
    for (const ev of [{}, { capped: false, isQuiet: () => false }]) {
      const r = G.guardWords(ws, sec, ev)
      if (T(r.words) !== s0 || r.verdict === 'loop') fail('real repeated speech was changed: ' + s0.slice(0, 40) + ' -> ' + T(r.words).slice(0, 60) + ' ' + r.verdict)
    }
    // and not even at the cap, as long as it does not reach the end of the output and sounds like speech
  }
  // evidence from the timing alone: a loop of words that last under 0.1 s each (not a person), and one over quiet sound
  const tiny = [...seq(speech, 0, 0.4), ...Array.from({ length: 60 }, (_, i) => ({ text: ' אז', start: 10 + i * 0.05, end: 10 + i * 0.05 + 0.04 })), ...seq('ואז הלכתי הביתה', 14, 0.4)]
  if (G.guardWords(tiny, 30).words.length !== tiny.length - 57) fail('words under 0.1 s are a loop: ' + G.guardWords(tiny, 30).words.length)
  // a stock-line credit in English needs a name, "subtitles by default" is a sentence
  if (G.isStock(W('Subtitles by John Smith')) !== true || G.isStock(W('subtitles by default are on')) !== false) fail('the English credit')
  // the first word of a restarted window is not the last one kept

  // --- the owner's clip: a phone's small model on 15 s of Hebrew (the text he reported), with the repetition such a model adds
  // His text as he wrote it has no loop: near-gibberish that is not repeated to the letter is the model's limit, and no guard may rewrite it.
  const reported = 'יאללה יחנשתי בנהל פאק נאמציה נאמצת'
  const rg = G.guardWords(W(reported, 2), 15)
  console.log('the reported text: "' + reported + '" -> "' + T(rg.words) + '" [' + rg.verdict + '] (unchanged: not a loop, the model\'s limit)')
  if (T(rg.words) !== reported) fail('the reported text was changed')
  // The same model stuck on the end of the clip (what a small model does on music or breath): the loop is cut.
  const stuck = reported + ' נאמצת נאמצת נאמצת נאמצת נאמצת נאמצת נאמצת'
  const og = G.guardWords(W(stuck, 0.8), 15, { capped: true })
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
