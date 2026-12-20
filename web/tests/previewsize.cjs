// The size the preview's canvases are drawn at: what the picture fills on the screen at no more than 2 px for each CSS pixel (an iPhone's 3x screen is not
// drawn at 3x), in steps of 160, between 640 and 1280; not measured yet: the most. Pure.
// Run: node tests/previewsize.cjs
const fs = require('fs')
const path = require('path')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/previewsize.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', code)(mod, mod.exports)
const { previewSide } = mod.exports
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const eq = (got, want, what) => { if (got !== want) fail(`${what}: ${got}, wanted ${want}`) }
eq(previewSide(0, 3), 1280, 'unmeasured')
eq(previewSide(NaN, 3), 1280, 'NaN')
// An iPhone (3x) showing a 16:9 clip 390 px wide: 780 px wanted (2x), 800 drawn; a portrait one 693 px tall: 1386 wanted, 1280 at most.
eq(previewSide(390, 3), 800, 'iPhone landscape clip')
eq(previewSide(693, 3), 1280, 'iPhone portrait clip')
// A 1x desktop: what it shows.
eq(previewSide(1000, 1), 1120, 'desktop 1x')
eq(previewSide(1600, 1), 1280, 'desktop wide')
eq(previewSide(100, 2), 640, 'small box')
// Never above 2x, never below 1x, never outside 640..1280, always a step.
for (let css = 1; css < 3000; css += 7) for (const dpr of [0, 0.5, 1, 1.5, 2, 3, 4]) {
  const s = previewSide(css, dpr)
  if (s < 640 || s > 1280 || s % 160 !== 0) fail(`out of range or step: ${css} ${dpr} -> ${s}`)
  if (s > Math.max(640, Math.ceil((css * Math.min(Math.max(dpr, 1), 2)) / 160) * 160)) fail(`above 2x: ${css} ${dpr} -> ${s}`)
  if (previewSide(css + 1, dpr) < s) fail(`smaller for a bigger box: ${css} ${dpr}`)
}
console.log('previewsize: ok')
