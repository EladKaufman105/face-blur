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
  const fwd = ms(S.repairWordTimes(W(c.in), false))
  if (JSON.stringify(fwd) !== JSON.stringify(c.fwd)) fail(c.why + ' (forward only): ' + JSON.stringify(fwd) + ' want ' + JSON.stringify(c.fwd))
  // the bleep span of every word holds the recognizer's time, the mended time and the forward-only time
  const out = S.repairWordTimes(W(c.in))
  out.forEach((w, i) => {
    const sp = S.bleepSpan(w), r = W(c.in)[i], f = c.fwd[i]
    const ok = (a, b) => sp.start <= a / 1000 + 1e-9 && sp.end >= b / 1000 - 1e-9
    if (!ok(c.out[i][1], c.out[i][2]) || !ok(f[1], f[2]) || !(sp.start <= r.start + 1e-9 && sp.end >= r.end - 1e-9)) fail(c.why + ': the bleep span of word ' + i + ' is short: ' + JSON.stringify(sp))
  })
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

// never less: a bleep over a word covers the time the recognizer gave it as well as the mended time (a mended word can start later)
{
  const raw = W([['אז', 5820, 5820], ['למה', 5820, 5860], ['אתה', 5860, 5910], ['הולך', 5910, 6270], ['לשם', 6270, 6940]])
  const r = S.repairWordTimes(raw)
  const h = r[3]
  if (!(h.start > 6.0 && h.rs === 5.91 && h.re === 6.27)) fail('the mended word does not keep the recognizer times: ' + JSON.stringify(h))
  const [bh] = S.bleepRanges(raw, new Set([3]))
  if (!(bh.start <= 5.91 && bh.end >= 6.27)) fail('the bleep of a word that moved later does not cover its recognized time: ' + JSON.stringify(bh))
}
// fuzz: random words (many collapsed, one-letter, digits, niqqud): mended twice = mended once, same length, in order, never a negative length,
// and the bleep span always holds the recognizer's time and the mended time
{
  let seed = 7
  const rnd = () => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed / 0x7fffffff }
  const texts = ['א', 'כן', 'למה', 'שלום', 'הגדולים', 'לוחצים', ',', 'x', '12', 'הַגְּדוֹלִים']
  const key = (a) => JSON.stringify(a.map((w) => [Math.round(w.start * 1000), Math.round(w.end * 1000)]))
  for (let it = 0; it < 30000; it++) {
    const n = 1 + Math.floor(rnd() * 7); let t = Math.floor(rnd() * 1000); const ws = []
    for (let i = 0; i < n; i++) { const len = rnd() < 0.4 ? Math.floor(rnd() * 3) * 20 : Math.floor(rnd() * 600); ws.push({ text: ' ' + texts[Math.floor(rnd() * texts.length)], start: t / 1000, end: (t + len) / 1000 }); t += len + (rnd() < 0.5 ? 0 : Math.floor(rnd() * 400)) }
    const r1 = S.repairWordTimes(ws), r2 = S.repairWordTimes(r1), fwdOf = S.repairWordTimes(ws, false)
    const sp0 = S.bleepSpan
    if (r1.length !== n || key(r1) !== key(r2)) fail('not stable: ' + key(ws) + ' -> ' + key(r1) + ' -> ' + key(r2))
    r1.forEach((w, i) => {
      if (w.end < w.start) fail('negative length ' + key(ws))
      const f = fwdOf[i]
      if (sp0(w).start > f.start + 1e-9 || sp0(w).end < f.end - 1e-9) fail('the bleep span misses the forward-only split ' + key(ws) + ' word ' + i)
      const sp = S.bleepSpan(w), ow = ws[i]
      if (sp.start > ow.start + 1e-9 || sp.end < ow.end - 1e-9 || sp.start > w.start + 1e-9 || sp.end < w.end - 1e-9) fail('span does not hold the times ' + key(ws))
    })
  }
}

// the word before took the collapsed word's time: the bleep reaches back over it (and the mended word starts earlier, not at 8.58)
{
  const raw = W([['שלום', 7000, 8580], ['הגדולים', 8580, 8580], ['לוחצים', 8580, 9050]])
  const [b] = S.bleepRanges(raw, new Set([1]))
  if (!(b.start < 7.7 && b.end >= 8.58)) fail('the bleep does not reach back: ' + JSON.stringify(b))
}
// the probe: a long word, then a collapsed one (its real audio 7.97-8.58): the bleep keeps the forward share, not only the backward one
{
  const raw = W([['לשם?', 6880, 7980], ['הגדוילים', 7980, 7980], ['לוחצים.', 7980, 8980]])
  const [b] = S.bleepRanges(raw, new Set([1]))
  if (!(b.start <= 7.18 + 1e-9 && b.end >= 8.55)) fail('the bleep of the probe: ' + JSON.stringify(b))
}
// tapping a word on and off adds nothing: the covered neighbour is masked while it is on, and nothing is left when it is off
{
  const raw = W([['לשם?', 6880, 7980], ['הגדוילים', 7980, 7980], ['לוחצים.', 7980, 8980]])
  const on = S.withCovered(raw, new Set([0]))
  if (!on.has(1) || on.has(2)) fail('covered by the first word: ' + [...on])
  if (S.bleepRanges(raw, new Set()).length !== 0 || S.withCovered(raw, new Set()).size !== 0) fail('something left after the tap off')
  const [r] = S.bleepRanges(raw, new Set([0]))
  if (!(r.start <= 6.88 + 1e-9 && r.end >= 7.98 - 1e-9 && r.end < 8)) fail('the first word bleep: ' + JSON.stringify(r))
}
// masking follows what is heard as a beep, as the app does: a bleep over the second word also covers the first (its recognized time
// was the second's), so the first is masked too; a bleep over the first alone masks only it
{
  const raw = W(vec.cases[0].in)
  const k = raw.findIndex((w) => w.text.trim() === 'הגדוילים')
  const cues = S.wordsToCues(raw)
  const c = cues.find((c) => c.wi.includes(k))
  const only = (i) => S.maskCue(c, raw, new Set([i]), [])
  if (only(k) !== '**** לוחצים.') fail('bleep over the first word: ' + only(k))
  if (only(k + 1) !== '**** ****.') fail('bleep over the second word: ' + only(k + 1))
}
console.log('PASS', JSON.stringify(b))
