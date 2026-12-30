// The shared vectors of masking an edited subtitle (shared/vectors/subs/align.json): the same file is run by the app's AlignVectorsTest, so
// both platforms are proven to mask the same text and to warn in the same cases. Pure (no browser). Run: node tests/alignvec.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (f) => {
  const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/' + f), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const mod = { exports: {} }
  new Function('module', 'exports', 'require', code)(mod, mod.exports, (name) => (name.startsWith('.') && name.endsWith('.ts') ? load(path.join(path.dirname(f), name)) : {}))
  return mod.exports
}
const { maskCue, maskWarning, splitWi, splitCue, tokensOf, dropCutWords, orphansOf } = load('subtitles.ts')
const { CutMap } = load('cutmap.ts')
const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/align.json'), 'utf8'))
// Russian has its own file: iOS reads align.json.
const ru = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/align_ru.json'), 'utf8'))
let bad = 0
for (const c of [...vec.cases, ...ru.cases]) {
  const bleeped = new Set(c.bleeped)
  const cue = { id: 1, start: c.cue.start, end: c.cue.end, text: c.cue.text, ...(c.cue.wi === null ? {} : { wi: c.cue.wi }) }
  const owned = new Set([...(c.cue.wi ?? []), ...(c.others ?? [])])
  const orphans = [...bleeped].filter((k) => !owned.has(k))
  const masked = maskCue(cue, c.words, bleeped, orphans)
  const warn = maskWarning(cue, c.words, bleeped, orphans)
  if (masked !== c.masked || warn !== c.warn) { bad++; console.error('FAIL', c.name, JSON.stringify({ got: masked, warn, want: c.masked, wantWarn: c.warn })) }
}
const read = (n) => JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/' + n + '.json'), 'utf8')).cases
const split = read('split')
for (const c of split) {
  const toks = tokensOf(c.cue.text)
  const got = splitWi(toks, c.cue.wi, c.words, c.bounds)
  let ok = JSON.stringify(got) === JSON.stringify(c.wi)
  if ('allowed' in c) {
    const bl = new Set(c.bleeped)
    const r = splitCue({ id: 1, start: c.cue.start, end: c.cue.end, text: c.cue.text, wi: c.cue.wi }, toks[c.bounds[1]].i, c.words, bl, orphansOf([{ id: 1, start: 0, end: 1, text: "", wi: c.cue.wi }], bl, c.words))
    ok = ok && (r !== null) === c.allowed && (!r || (r[0].text === c.a && r[1].text === c.b))
  }
  if (!ok) { bad++; console.error('FAIL split', c.name) }
}
const cut = read('cut')
for (const c of cut) {
  const cue = { id: 1, start: c.cue.start, end: c.cue.end, text: c.cue.text, ...(c.cue.wi ? { wi: c.cue.wi } : {}) }
  const r = dropCutWords([cue], new CutMap(c.cuts), c.words)[0]
  if ((r ? r.text : null) !== c.text || JSON.stringify(r && r.wi ? r.wi : null) !== JSON.stringify(c.wiAfter)) { bad++; console.error('FAIL cut', c.name) }
}
if (bad) { console.error('FAIL: ' + bad + ' of ' + vec.cases.length + ' vectors'); process.exit(1) }
console.log('alignvec ok: ' + (vec.cases.length + ru.cases.length) + ' mask, ' + split.length + ' split, ' + cut.length + ' cut vectors')
