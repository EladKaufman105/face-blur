// The export sheet's line about the faces (lib/exportfaces.ts, the app's EditModel.exportFaces): it never says more is blurred
// than the exported video shows. Pure: no browser. Run: node tests/exportfaces.cjs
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
const is = (what, got, blurred, visible) => { if (got.blurred !== blurred || got.visible !== visible) { failed++; console.log('FAIL', what, JSON.stringify(got), 'expected', blurred, visible) } else console.log('ok  ', what) }
const a = track(0, 0, 40), b = track(1, 0, 40, 0.7)
is('all blurred', count([a, b]), 2, 0)
is('one off', count([a, b], [1]), 1, 1)
is('all off', count([a, b], [0, 1]), 0, 2)
const two = [track(0, 0, 40, 0.3, { person: 0 }), track(1, 50, 40, 0.5, { person: 0 })]
is('one person in two stretches', count(two), 1, 0)
is('a person partly off is visible', count(two, [1]), 0, 1)
is('a blur by hand is one of its own', count([a, E.newTrack(5, 3, [0.5, 0.5, 0.1, 0.1])]), 2, 0)
is('only a blur by hand', count([E.newTrack(5, 3, [0.5, 0.5, 0.1, 0.1])]), 1, 0)
is('found none', count([]), 0, 0)
is('a blur wholly cut out is not counted', count([a, track(1, 50, 20, 0.7)], [], [[5, 7]]), 1, 0)
is('everything cut out', count([a], [], [[0, 4]]), 0, 0)
is('an off blur cut out stays visible', count([a, track(1, 50, 20, 0.7)], [1], [[5, 7]]), 1, 1)
is('partly cut, still blurred', count([a], [], [[0, 1]]), 1, 0)
is('an end cut short leaves it visible', count([E.setEnd(a, 30)]), 0, 1)
is('a start cut short leaves it visible', count([E.setStart(a, 5)]), 0, 1)
is('cut short only where the video is cut out', count([E.setEnd(a, 29)], [], [[3, 4]]), 1, 0)
is('dragged back', count([E.setEnd(E.setEnd(a, 20), 39)]), 1, 0)
is('dragged past and back', count([E.setEnd(E.setEnd(a, 60), 39)]), 1, 0)
is('moved, still blurred', count([E.shift(a, 0.01, 0)]), 1, 0)
const [l, r] = E.split(a, 20, 9)
is('both halves of a split', count([l, r]), 2, 0)
is('a half of a split off', count([l, r], [9]), 1, 1)
is('a half then cut short', count([E.setEnd(l, 10), r]), 1, 1)
is('a split after a cut short end', count(E.split(E.setEnd(a, 30), 20, 9)), 1, 1)
is('followed again', count([E.applyFollow(E.setEnd(a, 20), 10, { first: 10, boxes: boxes(16, 0.3) }, 0)]), 1, 0)
// Edited before the seen frames were kept: not known, so visible.
is('an old edited blur is not claimed', count([{ ...a, edited: true }]), 0, 1)
is('nor after another edit', count([E.setEnd({ ...a, edited: true }, 39)]), 0, 1)
if (failed) process.exit(1)
console.log('PASS')
`
process.stdout.write(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..'), encoding: 'utf8' }))
