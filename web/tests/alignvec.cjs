// The shared vectors of masking an edited subtitle (shared/vectors/subs/align.json): the same file is run by the app's AlignVectorsTest, so
// both platforms are proven to mask the same text and to warn in the same cases. Pure (no browser). Run: node tests/alignvec.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (f) => {
  const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/' + f), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const mod = { exports: {} }
  new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
  return mod.exports
}
const { maskCue, maskWarning } = load('subtitles.ts')
const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/align.json'), 'utf8'))
let bad = 0
for (const c of vec.cases) {
  const bleeped = new Set(c.bleeped)
  const cue = { id: 1, start: c.cue.start, end: c.cue.end, text: c.cue.text, ...(c.cue.wi === null ? {} : { wi: c.cue.wi }) }
  const owned = new Set([...(c.cue.wi ?? []), ...(c.others ?? [])])
  const orphans = [...bleeped].filter((k) => !owned.has(k))
  const masked = maskCue(cue, c.words, bleeped, orphans)
  const warn = maskWarning(cue, c.words, bleeped, orphans)
  if (masked !== c.masked || warn !== c.warn) { bad++; console.error('FAIL', c.name, JSON.stringify({ got: masked, warn, want: c.masked, wantWarn: c.warn })) }
}
if (bad) { console.error('FAIL: ' + bad + ' of ' + vec.cases.length + ' vectors'); process.exit(1) }
console.log('alignvec ok: ' + vec.cases.length + ' vectors')
