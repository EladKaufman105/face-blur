// The alert strip's rule for what is not a privacy gate (lib/stripscroll.ts; the app's AlertStrip.kt has the same): it never takes any of a gate that is
// in view out of view, whole or not (a gate taller than the strip, an opened one). Pure: no browser.
// Run: node tests/stripscroll.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/stripscroll.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
const { visible, gatesStayVisible, pickBring, pushedOut, nextQueue } = mod.exports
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
// Which waiting arrival is brought: a gate first (a plain alert that arrives before the gate's turn does not take it), the topmost among equals, none when nothing waits.
const same = (name, got, want) => eq(name, JSON.stringify(got), JSON.stringify(want))
eq('pick: nothing waits', pickBring([], [true, false]), -1)
eq('pick: a plain alert alone', pickBring([1], [true, false]), 1)
eq('pick: the gate waited, a plain alert came after it', pickBring([2, 1], [false, true, false]), 1)
eq('pick: the gate waited, the plain alert is above it', pickBring([0, 2], [false, false, true]), 2)
eq('pick: two gates, the topmost', pickBring([2, 1], [false, true, true]), 1)
eq('pick: two plain alerts, the topmost', pickBring([3, 2], [true, false, false, false]), 2)
eq('pick: a key that is gone is skipped', pickBring([-1, 1], [true, false]), 1)
// Which gates a move takes (some of) out of view: the one being brought is not told.
same('pushed: the other gate is pushed out', pushedOut([{ top: 0, bottom: 50 }, { top: 60, bottom: 110 }], 1, 60, VP), [0])
same('pushed: the moved one is not counted', pushedOut([{ top: 0, bottom: 50 }, { top: 60, bottom: 110 }], 0, 60, VP), [])
same('pushed: a gate that moves by a pixel is not told', pushedOut([{ top: 0, bottom: 50 }, { top: 60, bottom: 110 }], 1, 1, VP), [])
same('pushed: not a gate (null)', pushedOut([null, { top: 60, bottom: 110 }], 1, 60, VP), [])
same('pushed: out of view already', pushedOut([{ top: -200, bottom: -150 }, { top: 60, bottom: 110 }], 1, 60, VP), [])
same('pushed: moving back brings it more into view', pushedOut([{ top: -40, bottom: 10 }, { top: 60, bottom: 110 }], 1, -30, VP), [])
// The waiting arrivals across changes of the alerts (a gate waits for its frame; a plain alert comes in before it; a gate comes back when what pushed it out goes).
const K = (...a) => a
const noD = new Set()
same('queue: a first arrival', nextQueue([], K('a'), K('a', 'b'), [true, true], noD), ['b'])
same('queue: the gate waits and a plain alert arrives before the frame', nextQueue(['g|x'], K('g|x'), K('g|x', 'm|y'), [true, false], noD), ['g|x', 'm|y'])
eq('queue: and the gate is the one brought', pickBring(nextQueue(['g|x'], K('g|x'), K('g|x', 'm|y'), [true, false], noD).map((k) => ['g|x', 'm|y'].indexOf(k)), [true, false]), 0)
eq('queue: the plain alert is above the waiting gate, the gate is still brought', pickBring(nextQueue(['g|x'], K('g|x'), K('m|y', 'g|x'), [false, true], noD).map((k) => ['m|y', 'g|x'].indexOf(k)), [false, true]), 1)
same('queue: a waiting alert that went away is dropped', nextQueue(['g|x'], K('g|x', 'a'), K('a'), [true], noD), [])
same('queue: nothing came and nothing went', nextQueue([], K('a'), K('a'), [true], new Set(['a'])), [])
same('queue: alerts went away, a pushed-out gate comes back', nextQueue([], K('a', 'b'), K('a'), [true], new Set(['a'])), ['a'])
same('queue: alerts went away, a pushed-out plain alert is not brought', nextQueue([], K('a', 'b'), K('a'), [false], new Set(['a'])), [])
same('queue: alerts went away, the topmost pushed-out gate', nextQueue([], K('a', 'b', 'c'), K('a', 'c'), [true, true], new Set(['a', 'c'])), ['a'])
same('queue: a gate that is not pushed out stays', nextQueue([], K('a', 'b'), K('a'), [true], noD), [])
same('queue: an arrival with others going away is the arrival', nextQueue([], K('a', 'b'), K('a', 'c'), [true, true], new Set(['a'])), ['c'])
console.log('OK')
