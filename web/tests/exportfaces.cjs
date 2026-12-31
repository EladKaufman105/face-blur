// The export sheet's line about the faces (lib/exportfaces.ts, the app's EditModel.exportFaces): on how many faces the blur is on
// and on how many it is off. It claims no coverage. Pure: no browser. Run: node tests/exportfaces.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const X = await import('./src/lib/exportfaces.ts')
const E = await import('./src/lib/tracks.ts')
const R = await import('./src/lib/reid.ts')
const C = await import('./src/lib/cutmap.ts')
let failed = 0
const boxes = (n, cx) => Float32Array.from({ length: n * 4 }, (_, i) => [cx, 0.4, 0.1, 0.2][i % 4])
const track = (id, first, n, cx = 0.3, more = {}) => ({ id, first, boxes: boxes(n, cx), best: first, ...more })
// 10 frames a second.
const times = Float64Array.from({ length: 100 }, (_, i) => i / 10)
const count = (tracks, off = [], cuts = []) => X.exportFaces(R.peopleOf(tracks), new Set(off), times, new C.CutMap(cuts))
const is = (what, got, on, off) => { if (got.on !== on || got.off !== off) { failed++; console.log('FAIL', what, JSON.stringify(got), 'expected', on, off) } else console.log('ok  ', what) }
const a = track(0, 0, 40), b = track(1, 0, 40, 0.7)
is('all on', count([a, b]), 2, 0)
is('one off', count([a, b], [1]), 1, 1)
is('all off', count([a, b], [0, 1]), 0, 2)
const two = [track(0, 0, 40, 0.3, { person: 0 }), track(1, 50, 40, 0.5, { person: 0 })]
is('one person in two stretches', count(two), 1, 0)
is('a person partly off counts as off', count(two, [1]), 0, 1)
is('but not for a stretch wholly cut out', count(two, [1], [[5, 9]]), 1, 0)
is('a blur by hand is one of its own', count([a, E.newTrack(5, 3, [0.5, 0.5, 0.1, 0.1])]), 2, 0)
is('only a blur by hand', count([E.newTrack(5, 3, [0.5, 0.5, 0.1, 0.1])]), 1, 0)
is('found none', count([]), 0, 0)
is('a blur wholly cut out is not counted', count([a, track(1, 50, 20, 0.7)], [], [[5, 7]]), 1, 0)
is('nor an off one', count([a, track(1, 50, 20, 0.7)], [1], [[5, 7]]), 1, 0)
is('everything cut out', count([a], [], [[0, 4]]), 0, 0)
is('partly cut is in the video', count([a], [], [[0, 1]]), 1, 0)
// The line says whether the blur is on, never how much it covers: a blur cut short, moved or split is still on.
is('cut short: still only "on"', count([E.setEnd(a, 10)]), 1, 0)
is('moved: still only "on"', count([E.shift(a, 0.5, 0)]), 1, 0)
const [l, r] = E.split(a, 20, 9)
is('a half of a split off', count([l, r], [9]), 1, 1)
if (failed) process.exit(1)
console.log('PASS')
`
process.stdout.write(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..'), encoding: 'utf8' }))
