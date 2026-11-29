// The alert strip's rule for what is not a privacy gate (lib/stripscroll.ts; the app's AlertStrip.kt has the same): it never takes any of a gate that is
// in view out of view, whole or not (a gate taller than the strip, an opened one). Pure: no browser.
// Run: node tests/stripscroll.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/stripscroll.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
const { visible, gatesStayVisible } = mod.exports
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const eq = (name, got, want) => { if (got !== want) fail(`${name}: ${got} (wanted ${want})`) }
const VP = 120
eq('visible whole', visible({ top: 10, bottom: 60 }, VP), 50)
eq('visible cut at the top', visible({ top: -30, bottom: 40 }, VP), 40)
eq('visible cut at the bottom', visible({ top: 100, bottom: 160 }, VP), 20)
eq('visible out', visible({ top: 200, bottom: 260 }, VP), 0)
// A whole gate that would stay whole: the move is made.
eq('whole stays whole', gatesStayVisible([{ top: 0, bottom: 50 }], 0, VP), true)
eq('whole gate scrolled out', gatesStayVisible([{ top: 0, bottom: 50 }], 60, VP), false)
// A gate taller than the strip (top at 0, 998 high): a move down by 1238 takes all of it out of view; a small one takes part of it (more than a pixel).
eq('tall gate, out of view', gatesStayVisible([{ top: 0, bottom: 998 }], 1238, 60), false)
eq('tall gate, less in view', gatesStayVisible([{ top: -200, bottom: 798 }], 150, 60), true) // (still fills the strip)
eq('tall gate, part of it goes', gatesStayVisible([{ top: -940, bottom: 58 }], 30, 60), false)
// A gate partly in view (cut at the top) that the move takes further out: refused; one that comes more into view: allowed.
eq('partly in view, further out', gatesStayVisible([{ top: -40, bottom: 50 }], 30, VP), false)
eq('partly in view, more in view', gatesStayVisible([{ top: -40, bottom: 50 }], -30, VP), true)
// A gate that is out of view altogether is not protected (there is nothing to take).
eq('gate out of view', gatesStayVisible([{ top: 300, bottom: 400 }], 250, VP), true)
// Every gate counts.
eq('second gate suffers', gatesStayVisible([{ top: 0, bottom: 20 }, { top: 60, bottom: 110 }], -0, VP), true)
eq('second gate suffers 2', gatesStayVisible([{ top: 0, bottom: 20 }, { top: 90, bottom: 140 }], -50, VP), false)
console.log('OK')
