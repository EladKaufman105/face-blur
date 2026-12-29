// Subtitles in two languages at once: each runs on its own. A new word or a missing one in one language never moves, rescales or
// restarts the other (the app's TwoLanguageWordsTest). Pure: no browser.
// Run: node tests/wordsboth.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (file) => {
  const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const m = { exports: {} }
  new Function('module', 'exports', 'require', code)(m, m.exports, (name) => name.startsWith('.') ? load(path.join(path.dirname(file), name.endsWith('.ts') ? name : name + '.ts')) : require(name))
  return m.exports
}
const { drawCue, pop } = load(path.join(__dirname, '../src/lib/subrender.ts'))
const { DEFAULT_SUB_STYLE } = load(path.join(__dirname, '../src/lib/substyle.ts'))
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const same = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }

// A canvas that records each filled word with where it lands: its transform, place and size of letters.
function recorder() {
  let m = [1, 0, 0, 1, 0, 0]
  const stack = []
  const mul = (n) => { const [a, b, c, d, e, f] = m; m = [a * n[0] + c * n[1], b * n[0] + d * n[1], a * n[2] + c * n[3], b * n[2] + d * n[3], a * n[4] + c * n[5] + e, b * n[4] + d * n[5] + f] }
  const drawn = []
  const r = (v) => Math.round(v * 1000) / 1000
  const ctx = new Proxy({
    globalAlpha: 1, font: '',
    measureText: (t) => ({ width: t.length * 10 }),
    save() { stack.push(m) }, restore() { m = stack.pop() },
    translate(x, y) { mul([1, 0, 0, 1, x, y]) }, scale(x, y) { mul([x, 0, 0, y, 0, 0]) },
    rotate(a) { mul([Math.cos(a), Math.sin(a), -Math.sin(a), Math.cos(a), 0, 0]) },
    fillText(text, x, y) { drawn.push({ text, at: [...m, x, y].map(r), alpha: r(this.globalAlpha), font: this.font }) },
  }, { get: (o, k) => (k in o ? o[k] : () => {}), set: (o, k, v) => { o[k] = v; return true } })
  return { ctx, drawn, done: () => stack.length === 0 }
}
const W = 1000, H = 1000, END = 3
const HE = 'שלום לכולם', EN = 'hello to all of you'
const heT = [0, 1.5], enT = [0, 0.5, 1, 2, 2.5]
const style = { ...DEFAULT_SUB_STYLE, effect: 'oneWord', position: 0.5, shadow: false, outline: 0 }
const draw = (t, blocks = [HE, EN], times = [heT, enT], st = style) => {
  const r = recorder()
  drawCue(r.ctx, blocks, 0, END, t, st, W, H, times)
  if (!r.done()) fail('unbalanced save/restore')
  return r.drawn
}
const hebrew = (d) => d.filter((x) => /[א-ת]/.test(x.text))
const english = (d) => d.filter((x) => /[a-z]/.test(x.text))

// An English word starting leaves the Hebrew as it was, and the other way round.
for (const s of enT.slice(1)) {
  const before = hebrew(draw(s - 0.001))
  same('a Hebrew word is drawn', before.length, 1)
  same(`Hebrew just after the English word at ${s}`, hebrew(draw(s + 0.001)), before)
  same(`Hebrew while it pops at ${s}`, hebrew(draw(s + 0.09)), before)
}
same('English when a Hebrew word starts', english(draw(1.501)), english(draw(1.499)))

// A language with no word yet keeps its place; before either has a word nothing is drawn.
const late = [0.8, 0.9, 1, 2, 2.5]
same('no English yet', english(draw(0.7, [HE, EN], [heT, late])), [])
same('Hebrew before and after the first English word', hebrew(draw(0.85, [HE, EN], [heT, late])), hebrew(draw(0.7, [HE, EN], [heT, late])))
same('Hebrew where it is with English', hebrew(draw(0.7, [HE, EN], [heT, late])), hebrew(draw(0.7)))
same('English alone, in its lower place', draw(0.7, [HE, EN], [[0.8, 1.5], enT]), english(draw(0.7)))
same('neither yet', draw(0.7, [HE, EN], [[0.8, 0.9], late]), [])

// Whatever the effect, the Hebrew at a moment does not depend on when the English words are said.
for (const effect of ['none', 'fade', 'pop', 'highlight', 'wordBox', 'oneWord', 'typewriter', 'slideUp', 'zoom', 'rotate', 'glitch', 'flicker', 'wordPop', 'wordFade', 'activeZoom', 'bounce', 'shake', 'letters', 'typing']) {
  for (const t of [0.15, 0.56, 1.04, 2.9]) {
    const st = { ...style, effect }
    same(`${effect} at ${t}`, hebrew(draw(t, [HE, EN], [heT, enT], st)), hebrew(draw(t, [HE, EN], [heT, [0, 0.1, 0.2, 0.3, 0.4]], st)))
  }
}

// One language looks as it always did: the word in the middle of the subtitle, popping around that middle.
const base = 1000 * 0.055 * style.size * 1.25
for (const [t, scale] of [[0.5, pop(0)], [0.554, pop((0.554 - 0.5) * 1000 / 180)], [0.9, 1]]) {
  const [d] = draw(t, [EN], [enT])
  const [a, b, c, e, dx, dy, x, y] = d.at
  same(`one language: letters at ${t}`, d.text, 'to')
  const r = (v) => Math.round(v * 1000) / 1000
  same(`one language: place at ${t}`, [a, b, c, e, dx, dy, x, y], [r(scale), 0, 0, r(scale), r(500 * (1 - scale)), r(500 * (1 - scale)), 490, 500])
}
console.log('two languages, word by word: ok')
