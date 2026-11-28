// A bleep over a word covers the word, by the recognizer's token-level DTW times (the rule of DtwSpan.kt: start before the first letter,
// end after the last letter or at the comma, off the next word). The vectors are shared with the app's DtwSpanTest
// (shared/vectors/words/dtw.json: DTW times and the owner's by-ear marks of 16 words, numbers only). Pure: no browser. Run: node tests/dtwspan.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (f) => {
  const file = path.join(__dirname, '../src/' + f)
  const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const mod = { exports: {} }
  new Function('module', 'exports', 'require', code)(mod, mod.exports, (r) => (r.startsWith('.') && r.endsWith('.ts') ? load(path.relative(path.join(__dirname, '../src'), path.resolve(path.dirname(file), r))) : {}))
  return mod.exports
}
const S = load('lib/subtitles.ts'), C = load('gen/bleep.ts')
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/words/dtw.json'), 'utf8'))
const PAD = Math.round(C.BLEEP_PAD_S * 1000)
for (const c of vec.cases) {
  const ws = c.words
  let n = 0, covered = 0, over = 0, spill = 0
  ws.forEach((w, k) => {
    if (w.ends_comma !== (w.comma >= 0)) fail('word ' + w.i + ': ends_comma and comma disagree')
    const [s, e] = S.dtwSpanMs(w.first, w.last, w.comma, k + 1 < ws.length ? ws[k + 1].first : null)
    if (!(e > s)) fail('word ' + w.i + ': empty span')
    if (w.mark_start === undefined) return
    n++
    const a = s - PAD, b = e + PAD
    if (a <= w.mark_start && b >= w.mark_end) covered++
    else fail('word ' + w.i + ': the bleep ' + a + '..' + b + ' does not cover the word ' + w.mark_start + '..' + w.mark_end)
    over += Math.max(0, w.mark_start - a) + Math.max(0, b - w.mark_end)
    // what reaches into the speech of the other marked words
    ws.forEach((x, j) => { if (j !== k && x.mark_start !== undefined) spill += Math.max(0, Math.min(b, x.mark_end) - Math.max(a, x.mark_start)) })
  })
  if (n !== 16 || covered !== 16) fail(c.why + ': ' + covered + ' of ' + n + ' covered')
  console.log(`dtwspan: ${covered}/${n} marked words covered; mean over-coverage ${(over / n).toFixed(0)} ms, mean spill into the marked neighbours ${(spill / n).toFixed(0)} ms (with the ${PAD} ms pad)`)
}
// The web's words (the recognizer's start = the first token, end = the next token): the span never covers less than the word's own times did.
const words = vec.cases[0].words.map((w, k, a) => ({ text: ' w' + k, start: w.first / 1000, end: (k + 1 < a.length ? a[k + 1].first : w.last + 300) / 1000 }))
const before = words.map((w) => S.bleepSpan(w))
const withD = S.withDtwSpans(words)
withD.forEach((w, k) => {
  const sp = S.bleepSpan(w)
  if (sp.start > before[k].start + 1e-9 || sp.end < before[k].end - 1e-9) fail('web word ' + k + ': the span is shorter than before')
  if (Math.abs(sp.start - Math.max(0, words[k].start - C.DTW_LEAD_MS / 1000)) > 1e-9) fail('web word ' + k + ': the start is not the first token minus the lead: ' + sp.start)
})
// A word without DTW times is as it was.
if (S.bleepSpan({ text: 'x', start: 1, end: 2 }).end !== 2) fail('a word without a DTW span changed')
// Repair keeps the DTW span, saved or not.
const rep = S.repairWordTimes(withD)
rep.forEach((w, k) => { if (w.ds !== withD[k].ds || w.de !== withD[k].de) fail('repair lost the DTW span of word ' + k) })
// No next word, no cap; a comma that reaches further than the last letter's tail is kept; a close next word caps it but never under last + the minimum tail.
const [, e1] = S.dtwSpanMs(1000, 1200, -1, null), [, e2] = S.dtwSpanMs(1000, 1200, 1400, null), [, e3] = S.dtwSpanMs(1000, 1200, -1, 1250), [, e4] = S.dtwSpanMs(1000, 1200, -1, 1600)
if (e1 !== 1200 + C.DTW_TAIL_MS || e2 !== 1400 || e3 !== 1200 + C.DTW_MIN_TAIL_MS || e4 !== 1200 + C.DTW_TAIL_MS) fail('the rule: ' + [e1, e2, e3, e4])
console.log('dtwspan: ok')
