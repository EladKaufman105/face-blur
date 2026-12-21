// The breadcrumb of a running detection (lib/breadcrumb.ts; pure, no browser): written at once for a new phase and at most once a second inside one, kept as numbers and
// words only (no file name, nothing from a foreign value), read back after a kill into the crash report's line, taken out, and a page that is gone is told from a second
// tab that still runs. Run: node tests/breadcrumb.cjs
const { execFileSync } = require('child_process')
const script = `
globalThis.__CHANNEL__ = 'release'
const B = await import('./src/lib/breadcrumb.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const mem = () => { const d = new Map(); return { getItem: (k) => (d.has(k) ? d.get(k) : null), setItem: (k, v) => void d.set(k, String(v)), removeItem: (k) => void d.delete(k), d, writes: 0 } }
const counting = () => { const s = mem(); const set = s.setItem; s.setItem = (k, v) => { s.writes++; set(k, v) }; return s }
let clock = 1700000000000
const now = () => clock
const s = counting()
const w = B.crumbWriter({ at: clock, mode: 'normal', mb: 40, level: 1 }, now, s)
w.update({ phase: 'boot', backend: 'wasm' })
if (s.writes !== 1) fail('the first phase is written at once')
w.update({ phase: 'boot', backend: 'wasm' }); clock += 300; w.update({ phase: 'boot' })
if (s.writes !== 1) fail('the same phase is not written twice in a second: ' + s.writes)
w.update({ phase: 'detect loop', frame: 3, t: 0.1 })
if (s.writes !== 2) fail('a new phase is written at once')
for (let i = 0; i < 10; i++) { clock += 200; w.update({ phase: 'detect loop', frame: 10 + i, t: 1 + i / 30, side: 960, rate: 15, workers: 1, chk: 0, ver: 2, til: 0 }) }
if (s.writes < 4 || s.writes > 5) fail('about one write a second inside a phase (2 s = 2 more): ' + s.writes)
const c = B.readCrumb(s)
if (!c || c.phase !== 'detect loop' || c.backend !== 'wasm' || c.level !== 1 || c.side !== 960 || c.workers !== 1 || c.mode !== 'normal' || c.mb !== 40) fail('the record keeps what was said: ' + JSON.stringify(c))
if (c.el < 2 || c.el > 4) fail('seconds since the start: ' + c.el)
const raw = [...s.d.values()][0]
if (/walk|\\.mp4|blob:|file/i.test(raw)) fail('nothing like a file name is stored: ' + raw)
const text = B.crumbText(c)
for (const part of ['backend wasm', 'level 1', 'phase "detect loop"', 'frame ', 'fine side 960', 'workers 1', 'check 0 ms, verify 2 ms, tiles 0 ms', 's after the start']) if (!text.includes(part)) fail('the report line has ' + part + ': ' + text)
// A new write after a gap in the same phase.
clock += 1500; w.update({ phase: 'detect loop', frame: 99 })
if (B.readCrumb(s).frame !== 99) fail('a later write in the same phase')
// An end takes the record away.
w.end()
if (B.readCrumb(s) !== null || s.d.size !== 0) fail('the record is gone at the end')
// Taken out once.
w.update({ phase: 'grouping' })
if (!B.takeCrumb(s) || B.takeCrumb(s) !== null) fail('taken once')
// Broken and foreign values are nothing; odd fields are cleaned.
for (const bad of ['{', 'null', '[]', '{"at":"x"}', '']) { const t = mem(); t.setItem('onit.crumb', bad); if (B.readCrumb(t) !== null) fail('broken: ' + bad) }
const t = mem(); t.setItem('onit.crumb', JSON.stringify({ at: 1, upd: 2, sid: 'a', mode: 'x'.repeat(99) + '/home/me/secret.mp4', mb: 'big', phase: 'p'.repeat(99), backend: 5, frame: 'x', mem: [1, 'a', 3], extra: 'zzz' }))
const o = B.readCrumb(t)
if (!o || o.mode.length > 20 || o.mb !== 0 || o.phase.length > 40 || o.frame !== undefined || o.mem !== undefined || 'extra' in o) fail('odd fields cleaned: ' + JSON.stringify(o))
// A page that is gone (another page's record, untouched for 20 s) is told from a second tab's live one and from my own.
const u = mem()
B.saveCrumb({ sid: 'other', at: 1, upd: 1000, mode: 'normal', backend: 'wasm', level: 1, phase: 'detect loop', mb: 1, el: 5 }, u)
if (B.orphanCrumb(1000 + 5000, u, 'me') !== null) fail('a record touched 5 s ago is a live tab')
if (B.orphanCrumb(1000 + 30000, u, 'other') !== null) fail('my own record is not an orphan')
if (!B.orphanCrumb(1000 + 30000, u, 'me') || B.readCrumb(u) !== null) fail('a record untouched for 30 s is a page that is gone, and is taken out')
// No storage, or one that throws: never an error.
B.saveCrumb({ sid: 'a', at: 1, upd: 1, mode: 'n', mb: 1, backend: 'w', level: 0, phase: 'p', el: 0 }, null); B.clearCrumb(null)
if (B.readCrumb(null) !== null || B.orphanCrumb(1e12, null) !== null) fail('no storage')
const bad = { getItem() { throw new Error('denied') }, setItem() { throw new Error('denied') }, removeItem() { throw new Error('denied') } }
B.saveCrumb({ sid: 'a', at: 1, upd: 1, mode: 'n', mb: 1, backend: 'w', level: 0, phase: 'p', el: 0 }, bad); B.clearCrumb(bad)
if (B.readCrumb(bad) !== null) fail('a storage that throws')
console.log(JSON.stringify({ ok: true }))
`
const out = execFileSync('node', ['--input-type=module', '-e', script], { cwd: require('path').join(__dirname, '..'), encoding: 'utf8' })
const r = JSON.parse(out.trim().split('\n').pop())
if (r.fail) { console.log('FAIL', r.fail); process.exit(1) }
console.log('breadcrumb ok')
