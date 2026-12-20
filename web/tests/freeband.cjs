// The "+N" task list's room (lib/freeband.ts, StatusStrip.tsx): the tallest band of the screen that no privacy element and no strip covers, and none when no band is
// 48 px tall (the list must not open then). Pure: no browser.
// Run: node tests/freeband.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/freeband.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
const { freeBands, listBand, MIN_BAND } = mod.exports
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const eq = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }
eq('min band', MIN_BAND, 48)
eq('nothing covered', freeBands(4, 636, []), [[4, 636]])
eq('a cut in the middle leaves two, the tallest first', freeBands(4, 636, [[100, 200]]), [[200, 636], [4, 100]])
eq('a cut at the top', freeBands(4, 636, [[-10, 50]]), [[50, 636]])
eq('a cut over everything', freeBands(4, 636, [[0, 640]]), [])
eq('two cuts', freeBands(4, 636, [[100, 200], [300, 600]]), [[600, 636], [200, 300], [4, 100]].sort((a, b) => (b[1] - b[0]) - (a[1] - a[0])))
// The list is drawn in the tallest band that is at least 48 px.
eq('the band of a phone', listBand(4, 636, [[100, 200]]), [200, 636])
eq('exactly 48', listBand(4, 636, [[0, 100], [148, 640]]), [100, 148])
eq('47 px: none', listBand(4, 636, [[0, 100], [147, 640]]), null)
// A landscape phone (740x300) with the strip, a caveat and the alert strip: no band is tall enough.
eq('landscape: none', listBand(4, 296, [[0, 110], [112, 160], [162, 240], [242, 300]]), null)
eq('landscape: a band of 60 is enough', listBand(4, 296, [[0, 60], [120, 300]]), [60, 120])
eq('no cuts at all, a short screen', listBand(4, 40, []), null)
console.log('OK')
