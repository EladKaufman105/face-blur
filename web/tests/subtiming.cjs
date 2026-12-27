// When subtitles show (lib/cueshow.ts, the app's CueShow): the shift of all of them and "no gaps" (shared/vectors/subs/timing.json, the app's
// CueShowTest). Display only: the stored cues, their words, the bleeps and what is masked are the same whatever the setting. Pure: no browser.
// Run: node tests/subtiming.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const load = (file) => {
  const code = ts.transpileModule(fs.readFileSync(file, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
  const mod = { exports: {} }
  new Function('module', 'exports', 'require', code)(mod, mod.exports, (name) => name.startsWith('.') ? load(path.join(path.dirname(file), name.endsWith('.ts') ? name : name + '.ts')) : require(name))
  return mod.exports
}
const lib = (name) => load(path.join(__dirname, '../src/lib', name))
const { cueShow, snapShift, timingOf } = lib('cueshow.ts')
const { atShownTimes } = lib('shownexport.ts')
const { maskCue, dropCutWords, toSrt, parseSrt, bleepRanges } = lib('subtitles.ts')
const { CutMap } = lib('cutmap.ts')
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const same = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }
const ms = (s) => Math.round(s * 1000)
const secs = (list) => list.map((r) => r.map((x) => x / 1000))
const V = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/timing.json')))

for (const c of V.cases) {
  const view = cueShow(secs(c.cuts), { shift: c.shift / 1000, noGaps: c.noGaps }, c.videoEnd / 1000)
  same(c.name, view.times(c.cues.map(([a, b]) => ({ start: a / 1000, end: b / 1000 }))).map((s) => [ms(s.start), ms(s.end), ms(s.sayEnd)]), c.out)
}
for (const c of V.points) {
  const view = cueShow(secs(c.cuts), { shift: c.shift / 1000, noGaps: false }, 10)
  same(c.name, [ms(view.point(c.t / 1000)), ms(view.stored(c.t / 1000)), ms(view.stored(c.t / 1000, true))], [c.point, c.stored, c.storedEnd])
}
for (const c of V.words) {
  const view = cueShow([], { shift: c.shift / 1000, noGaps: false }, 10)
  same(c.name, view.words(c.times.map((x) => x / 1000), { start: c.shown[0] / 1000, end: c.shown[1] / 1000, sayEnd: c.shown[2] / 1000 }).map(ms), c.out)
}
same('snapped to the step', [snapShift(0.074), snapShift(-0.076), snapShift(3), snapShift(-3), snapShift(NaN), snapShift(-0.01)], [0.05, -0.1, 1, -1, 0, 0])
same('an older project', timingOf(undefined), { shift: 0, noGaps: false })

// ---- random subtitles: in order, inside the video, never over each other, none lost
let seed = 11
const rnd = () => (seed = (seed * 48271) % 2147483647) / 2147483647
for (let run = 0; run < 4000; run++) {
  const list = []
  let t = rnd() * 0.5
  for (let i = 0, n = 1 + Math.floor(rnd() * 8); i < n; i++) {
    const len = 0.05 + rnd() * 2
    list.push({ start: t, end: t + len })
    t += len + (rnd() < 0.4 ? 0 : rnd() * 2)
  }
  const videoEnd = list[list.length - 1].end + (rnd() < 0.5 ? 0 : rnd())
  const cuts = []
  for (let at = rnd() * 3; rnd() < 0.5 && at < videoEnd; at += 1 + rnd() * 3) cuts.push([at, at + rnd()])
  const cm = new CutMap(cuts)
  const timing = { shift: snapShift(rnd() * 2 - 1), noGaps: rnd() < 0.5 }
  const view = cueShow(cuts, timing, videoEnd)
  const out = view.times(list)
  const why = () => JSON.stringify({ list, cuts, timing, videoEnd, out })
  // (One cut out of the video entirely shows nowhere and stays as stored.)
  let prev = null
  for (let i = 0; i < out.length; i++) {
    const c = out[i]
    if (!(cm.kept(list[i].start, list[i].end) > 0.001)) continue
    if (!(c.start >= 0 && c.end > c.start && c.end <= videoEnd + 1e-6 && c.sayEnd <= c.end + 1e-6 && c.sayEnd > c.start - 1e-6)) fail('out of range: ' + why())
    if (prev && cm.out(c.start) < cm.out(prev.end) - 1e-6) fail('over its neighbour: ' + why())
    prev = c
    if (cm.kept(list[i].start, list[i].end) > 0.001 && !(cm.kept(c.start, c.end) > 0.001)) fail('a subtitle vanished: ' + why())
  }
}

// ---- privacy: only times change. A recognized line and a typed one (its words go by its time), with a bleeped word each.
const words = [['אחת', 1, 1.4], ['סוד', 1.5, 1.9], ['שלוש', 4, 4.4], ['אבג', 4.5, 4.9]].map(([text, start, end]) => ({ text: ' ' + text, start, end }))
const bleeped = new Set([1, 3])
const cues = [{ id: 1, start: 0.9, end: 1.9, text: 'אחת סוד', wi: [0, 1] }, { id: 2, start: 3.9, end: 5, text: 'שלוש אבג' }]
const before = JSON.stringify([cues, words, [...bleeped], bleepRanges(words, bleeped)])
const written = (timing) => atShownTimes(dropCutWords(cues, new CutMap([]), words, (c) => maskCue(c, words, bleeped)), cues, words, [], timing, 6)
const plain = written({ shift: 0, noGaps: false })
if (!plain.every((c) => c.text.includes('****'))) fail('the bleeped words are masked: ' + JSON.stringify(plain))
for (let step = -20; step <= 20; step++) {
  for (const noGaps of [false, true]) {
    const out = written({ shift: step / 20, noGaps })
    same(`the text at ${step / 20} s, no gaps ${noGaps}`, out.map((c) => [c.id, c.text, c.wi]), plain.map((c) => [c.id, c.text, c.wi]))
  }
}
same('nothing stored changed', JSON.stringify([cues, words, [...bleeped], bleepRanges(words, bleeped)]), before)
// The .srt has the shown times, and read back into the stored ones (as an import does) shows the same: never shifted twice.
const timing = { shift: 0.3, noGaps: false }, view = cueShow([], timing, 6)
const file = parseSrt(toSrt(written(timing)))
same('the SRT has the shown times', file.map((c) => [ms(c.start), ms(c.end)]), [[1200, 2200], [4200, 5300]])
const back = file.map((c) => ({ ...c, start: view.stored(c.start), end: view.stored(c.end, true) }))
same('and shows the same once imported', view.times(back).map((c) => [ms(c.start), ms(c.end)]), file.map((c) => [ms(c.start), ms(c.end)]))
console.log('PASS')
