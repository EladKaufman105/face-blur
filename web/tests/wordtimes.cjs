// Collapsed word times (start = end, the next word with both) are mended, and a bleep over such a word has a length, covers the
// word and reaches a little past it. The vectors are shared with the app's WordTimesTest (shared/vectors/words/repair.json).
// Pure: no browser. Run: node tests/wordtimes.cjs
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
const S = load('lib/subtitles.ts'), V = load('lib/voice.ts'), C = load('gen/bleep.ts')
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/words/repair.json'), 'utf8'))
const W = (a) => a.map(([text, s, e]) => ({ text: ' ' + text, start: s / 1000, end: e / 1000 }))
const ms = (ws) => ws.map((w) => [w.text.trim(), Math.round(w.start * 1000), Math.round(w.end * 1000)])
for (const c of vec.cases) {
  const got = ms(S.repairWordTimes(W(c.in)))
  if (JSON.stringify(got) !== JSON.stringify(c.out)) fail(c.why + ': ' + JSON.stringify(got) + ' want ' + JSON.stringify(c.out))
}
// words that are fine are the very objects; nothing changes twice
const fine = W([['שלום', 1000, 1500], ['לכולם', 1600, 2500]])
const r = S.repairWordTimes(fine)
if (r[0] !== fine[0] || r[1] !== fine[1]) fail('a fine word was copied')
for (const c of vec.cases) { const once = S.repairWordTimes(W(c.in)); const twice = S.repairWordTimes(once); if (JSON.stringify(ms(twice)) !== JSON.stringify(ms(once))) fail('not stable: ' + c.why) }
// the owner's video: bleeping הגדוילים (index 15) gives a range over the whole word (7.97-8.58 by its energy), not an empty one
const real = W(vec.cases[0].in)
const k = real.findIndex((w) => w.text.trim() === 'הגדוילים')
const [b] = S.bleepRanges(real, new Set([k]))
if (!(b.end - b.start > 0.5 && b.start <= 7.98 && b.end >= 8.5)) fail('the bleep of the collapsed word: ' + JSON.stringify(b))
// speech: a 16 kHz noise-like signal; the bleep replaces the word with a beep, and the pad reaches past it
const rate = 16000
const x = new Float32Array(rate * 10)
let seed = 1; for (let i = 0; i < x.length; i++) { seed = (seed * 1103515245 + 12345) & 0x7fffffff; x[i] = ((seed / 0x7fffffff) - 0.5) * 0.4 }
const y = V.processVoice(x, rate, 'none', [b], true)
const same = (a0, a1) => { let d = 0; for (let i = Math.round(a0 * rate); i < Math.round(a1 * rate); i++) d = Math.max(d, Math.abs(x[i] - y[i])); return d === 0 }
if (same(b.start + 0.02, b.end - 0.02)) fail('the speech is still there inside the bleep')
if (same(b.start - C.BLEEP_PAD_S + 0.015, b.start)) fail('no pad before the word')
if (same(b.end, b.end + C.BLEEP_PAD_S - 0.015)) fail('no pad after the word')
if (!same(b.start - C.BLEEP_PAD_S - 0.02, b.start - C.BLEEP_PAD_S - 0.012)) fail('the sound before the pad changed')
console.log('PASS', JSON.stringify(b))
