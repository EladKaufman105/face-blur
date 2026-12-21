// The low-memory profile's pure parts (lib/lowmem.ts; no browser): which devices get it (iPhone, iPad also with the desktop site, 4 GB or less), the level a
// kill steps it down to, the flag that remembers a kill (and forgets it after a detection that ended well), what each level changes, and the one-heavy-job-at-a-time
// line (a second job waits, a cancel leaves the line, a normal device never waits). Run: node tests/lowmemlogic.cjs
const { execFileSync } = require('child_process')
const script = `
globalThis.__CHANNEL__ = 'release'
const M = await import('./src/lib/lowmem.ts')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const IPHONE = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.6.1 Mobile/15E148 Safari/604.1'
const IPAD_DESKTOP = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15'
const MAC = IPAD_DESKTOP
const ANDROID = 'Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36'
const WIN = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36'
const e = (ua, maxTouchPoints = 0, deviceMemory) => ({ ua, maxTouchPoints, deviceMemory })
// Who gets the profile.
if (M.levelOf(e(IPHONE, 5), 0) !== 1) fail('an iPhone (no deviceMemory in WebKit) gets level 1')
if (M.levelOf(e(IPAD_DESKTOP, 5), 0) !== 1) fail('an iPad asking for the desktop site (Macintosh + a touch screen) gets level 1')
if (M.levelOf(e(MAC, 0), 0) !== 0) fail('a Mac with no touch screen gets none')
if (M.levelOf(e(MAC, 1), 0) !== 0) fail('one touch point is not an iPad')
if (M.levelOf(e(ANDROID, 5, 4), 0) !== 1) fail('4 GB gets level 1')
if (M.levelOf(e(ANDROID, 5, 2), 0) !== 1) fail('2 GB gets level 1')
if (M.levelOf(e(ANDROID, 5, 8), 0) !== 0) fail('8 GB gets none')
if (M.levelOf(e(WIN, 0, 8), 0) !== 0) fail('a computer gets none')
if (M.levelOf(e(WIN, 0, undefined), 0) !== 0) fail('no deviceMemory on a computer: none')
if (!M.isIOS(e(IPHONE, 5)) || M.isIOS(e(ANDROID, 5, 4))) fail('isIOS')
// A kill steps down, on any device.
if (M.levelOf(e(IPHONE, 5), 1) !== 2) fail('a killed iPhone gets level 2')
if (M.levelOf(e(WIN, 0, 8), 1) !== 2) fail('a killed computer steps down too')
// The kill flag: counted, forgotten after a detection that ended well, never an error without storage.
const mem = () => { const d = new Map(); return { getItem: (k) => (d.has(k) ? d.get(k) : null), setItem: (k, v) => void d.set(k, String(v)), removeItem: (k) => void d.delete(k), d } }
let s = mem()
if (M.killedCount(s) !== 0) fail('no kill at first')
M.noteKilled(s); M.noteKilled(s)
if (M.killedCount(s) !== 2) fail('two kills counted')
M.noteDetectionOk(s)
if (M.killedCount(s) !== 0 || s.d.size !== 0) fail('a good detection forgets the kills')
s = mem(); s.setItem('onit.lowmem.killed', 'x')
if (M.killedCount(s) !== 0) fail('a broken flag is none')
s.setItem('onit.lowmem.killed', '-3')
if (M.killedCount(s) !== 0) fail('a negative flag is none')
// An iPhone or iPad is trusted again only after three good runs (one good run at the lighter level proved little on a real iPhone).
s = mem()
M.noteKilled(s, true)
if (M.killedCount(s) !== M.IOS_GOOD_RUNS || M.IOS_GOOD_RUNS !== 3) fail('a kill on iOS needs three good runs')
M.noteDetectionOk(s, true); M.noteDetectionOk(s, true)
if (M.killedCount(s) !== 1 || M.levelOf(e(IPHONE, 5), M.killedCount(s)) !== 2) fail('two good runs on iOS: still level 2')
M.noteDetectionOk(s, true)
if (M.killedCount(s) !== 0 || s.d.size !== 0) fail('the third good run on iOS forgets the kill')
M.noteKilled(s, true); M.noteKilled(s, true)
if (M.killedCount(s) !== 4) fail('kills on top of the probation add up: ' + M.killedCount(s))
s = mem(); M.noteKilled(s, false); M.noteDetectionOk(s, false)
if (M.killedCount(s) !== 0) fail('elsewhere one good run forgets the kill')
M.noteKilled(null); M.noteDetectionOk(null)
const bad = { getItem() { throw new Error('denied') }, setItem() { throw new Error('denied') }, removeItem() { throw new Error('denied') } }
M.noteKilled(bad); M.noteDetectionOk(bad)
if (M.killedCount(bad) !== 0) fail('a storage that throws')
// iPhone and iPad detect on the plain CPU path (never WebGPU); a computer and an Android phone are left to choose; the address still decides.
if (M.detectBackendOf(e(IPHONE, 5), '') !== 'wasm') fail('an iPhone detects on wasm')
if (M.detectBackendOf(e(IPAD_DESKTOP, 5), '') !== 'wasm') fail('an iPad (desktop site) detects on wasm')
if (M.detectBackendOf(e(IPHONE, 5), '?x=1') !== 'wasm') fail('an iPhone with other params detects on wasm')
if (M.detectBackendOf(e(WIN, 0, 8), '') !== undefined || M.detectBackendOf(e(MAC, 0), '') !== undefined) fail('a computer chooses by itself')
if (M.detectBackendOf(e(ANDROID, 5, 4), '') !== undefined) fail('a low-memory Android phone keeps its choice (the rule is for iOS)')
if (M.detectBackendOf(e(IPHONE, 5), '?backend=webgpu') !== 'webgpu') fail('?backend=webgpu still decides, to compare on a device')
if (M.detectBackendOf(e(WIN, 0, 8), '?backend=wasm') !== 'wasm') fail('?backend=wasm decides')
// What a level changes.
if (M.profileOf(0) !== null) fail('level 0 has no profile')
const p1 = M.profileOf(1), p2 = M.profileOf(2)
if (p1.workers !== 1 || !p1.noSpare || !p1.freeCheck) fail('level 1: one detector, no spare, the check gives its session back')
if (p1.capSide !== 0 || p1.noTiles) fail('level 1 never lowers what is found (no side cap, tiles as asked)')
if (p2.workers !== 1 || !p2.noSpare || p2.capSide !== 640 || !p2.noTiles) fail('level 2: a smaller pass and no tiles (the detection is then marked reduced by the worker)')
// Why a detection was reduced.
const R = await import('./src/lib/reducedby.ts')
if (R.reducedBy(false, false) !== undefined || R.reducedBy(true, false) !== 'memory' || R.reducedBy(false, true) !== 'slow' || R.reducedBy(true, true) !== 'both') fail('reducedBy')
if (R.joinReducedBy('memory', 'slow') !== 'both' || R.joinReducedBy(undefined, 'slow') !== 'slow' || R.joinReducedBy('both', undefined) !== 'both' || R.joinReducedBy() !== undefined) fail('joinReducedBy never loses a reason')
// A waiting task is never the lead line while another task runs (its Cancel stays in view), and a wait can be cancelled by its own Cancel.
const T = await import('./src/lib/tasks.ts')
const lead = T.sortedTasks([{ id: 'wait-faces', kind: 'faces', label: 'w', progress: null, waiting: true }, { id: 'speech', kind: 'speech', label: 's', progress: 0.1, onCancel() {} }])
if (lead[0].id !== 'speech') fail('the running job leads, the waiting one follows: ' + lead.map((x) => x.id))
if (T.sortedTasks([{ id: 'a', kind: 'speech', label: 'a', progress: null, waiting: true }, { id: 'b', kind: 'faces', label: 'b', progress: null, waiting: true }])[0].id !== 'b') fail('two waiting tasks keep the usual order')
// One heavy job at a time.
const order = []
const waitEvents = []
const a = await M.heavy(undefined, true, (w) => waitEvents.push('a' + w))
order.push('a')
if (waitEvents.length) fail('the first job never waits')
let bGot = false
const bP = M.heavy(undefined, true, (w) => waitEvents.push('b' + w)).then((f) => { bGot = true; order.push('b'); return f })
await new Promise((r) => setTimeout(r, 30))
if (bGot) fail('the second heavy job waits')
if (M.heavyJobs() !== 2) fail('two in the line: ' + M.heavyJobs())
a()
const b = await bP
if (order.join() !== 'a,b') fail('in order')
if (waitEvents.join() !== 'btrue,bfalse') fail('the waiting job says it waits, then that it stopped: ' + waitEvents.join())
// A cancel leaves the line, and the next one is not blocked by it.
const ctl = new AbortController()
const cP = M.heavy(ctl.signal, true).then(() => 'got', () => 'aborted')
await new Promise((r) => setTimeout(r, 10))
ctl.abort()
if ((await cP) !== 'aborted') fail('a cancelled job leaves the line')
let dGot = false
const dP = M.heavy(undefined, true).then((f) => { dGot = true; return f })
await new Promise((r) => setTimeout(r, 30))
if (dGot) fail('a job behind a cancelled one still waits for the one running')
b()
const d = await dP
if (!dGot) fail('the line goes on after a cancel')
d()
if (M.heavyJobs() !== 0) fail('all released: ' + M.heavyJobs())
// A wait ended by the strip's own Cancel (no signal from the editor) leaves the line.
{
  const first = await M.heavy(undefined, true)
  let cancel
  const ev = []
  const w = M.heavy(undefined, true, (waiting, c) => { ev.push(waiting); if (waiting) cancel = c }).then(() => 'got', () => 'aborted')
  await new Promise((r) => setTimeout(r, 10))
  if (!cancel) fail('the waiting job is given a cancel')
  cancel()
  if ((await w) !== 'aborted') fail('its own Cancel ends the wait')
  if (ev.join() !== 'true,false') fail('the wait is reported over: ' + ev.join())
  first()
}
// Background work (the filmstrip, the prepared detector) hears every start and end of a heavy job and of a named background job.
{
  let pings = 0
  const off = M.onQuiet(() => { pings++ })
  const a = await M.heavy(undefined, true)
  if (pings !== 1 || M.heavyJobs() !== 1) fail('a heavy job starting is heard: ' + pings)
  a()
  if (pings !== 2 || M.heavyJobs() !== 0) fail('a heavy job ending is heard: ' + pings)
  M.bgBegin('thumbs'); M.bgBegin('thumbs')
  if (!M.bgRunning('thumbs') || pings !== 3) fail('a background job is named once: ' + pings)
  M.bgEnd('thumbs'); M.bgEnd('thumbs')
  if (M.bgRunning('thumbs') || pings !== 4) fail('and ends once: ' + pings)
  off()
  M.bgBegin('x'); M.bgEnd('x')
  if (pings !== 4) fail('a listener that left hears nothing')
}
// A normal device never waits.
const x = await M.heavy(undefined, false), y = await M.heavy(undefined, false)
x(); y()
if (M.heavyJobs() !== 0) fail('a normal device counts nothing')
console.log(JSON.stringify({ ok: true }))
`
const out = execFileSync('node', ['--input-type=module', '-e', script], { cwd: require('path').join(__dirname, '..'), encoding: 'utf8' })
const r = JSON.parse(out.trim().split('\n').pop())
if (r.fail) { console.log('FAIL', r.fail); process.exit(1) }
console.log('lowmemlogic ok')
