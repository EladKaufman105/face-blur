// The full-screen preview's time maps (pure): CutMap.snapKept (a time in a cut goes to the first kept time after it, or to the last kept time
// where the cut runs to the end) and CutMap.src (the exported timeline's time back to the source: the inverse of out, never inside a cut).
// Run: node tests/cutsnap.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/cutmap.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
const { CutMap } = mod.exports
const ok = (c, m) => { if (!c) { console.error('FAIL', m); process.exit(1) } }
const near = (a, b) => Math.abs(a - b) < 1e-9
const step = 1 / 30
const cm = new CutMap([[2, 3], [5, 6]])
ok(near(cm.snapKept(1, 10, step), 1), 'a kept time stays')
ok(near(cm.snapKept(2, 10, step), 3), 'the cut start goes to its end')
ok(near(cm.snapKept(2.5, 10, step), 3), 'inside a cut goes to its end')
ok(near(cm.snapKept(3, 10, step), 3), 'the cut end is kept')
const tail = new CutMap([[8, 10]])
ok(near(tail.snapKept(9, 10, step), 8 - step), 'a cut to the end goes to the last kept time')
for (let t = 0; t < 10; t += 0.05) {
  const e = cm.out(t)
  const s = cm.src(e, 10, step)
  ok(!cm.isCut(s) || s >= 10, `src(out(${t})) = ${s} is inside a cut`)
  if (!cm.isCut(t)) ok(near(s, t) || Math.abs(s - t) < 1e-6, `src(out(${t})) = ${s}`)
}
ok(near(cm.src(2, 10, step), 3), 'the exported time at a cut goes to the kept time after it')
ok(near(cm.src(0, 10, step), 0), 'zero is zero')
ok(near(new CutMap([]).src(4.2, 10, step), 4.2), 'no cuts: identity')
// A cut to the end: the end of the exported timeline (and anything past it) is the last kept time, never inside the cut.
ok(near(tail.src(tail.out(10), 10, step), 8 - step), 'the exported end with a tail cut is the last kept time')
ok(near(tail.src(8, 10, step), 8 - step), 'the exported time at the tail cut is the last kept time')
ok(near(tail.src(5, 10, step), 5), 'before a tail cut: the same time')
const two = new CutMap([[2, 3], [8, 10]])
ok(near(two.src(two.out(10), 10, step), 8 - step) && !two.isCut(two.src(7, 10, step)), 'a middle cut and a tail cut')
console.log('cutsnap ok')
