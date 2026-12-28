// When subtitles show (lib/cueshow.ts, the app's CueShow): the shift of all of them and "no gaps" (shared/vectors/subs/timing.json, the app's
// CueShowTest). Display only: the stored cues, their words, the bleeps and what is masked are the same whatever the setting; times are set by
// hand only with no shift. Ends with a seeded run of random editing, each sequence against the same one with no setting at all. Pure: no browser.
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
const { cueShow, snapShift, timingOf, handTimesAllowed } = lib('cueshow.ts')
const { atShownTimes } = lib('shownexport.ts')
const S = lib('subtitles.ts')
const { maskCue, maskWarning, handWords, dropCutWords, toSrt, parseSrt, bleepRanges } = S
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
  same(c.name, [ms(view.point(c.t / 1000)), ms(view.stored(c.t / 1000))], [c.point, c.stored])
}
for (const c of V.words) {
  const view = cueShow([], { shift: c.shift / 1000, noGaps: false }, 10)
  same(c.name, view.words(c.times.map((x) => x / 1000), { start: c.shown[0] / 1000, end: c.shown[1] / 1000, sayEnd: c.shown[2] / 1000 }).map(ms), c.out)
}
same('snapped to the step', [snapShift(0.074), snapShift(-0.076), snapShift(3), snapShift(-3), snapShift(NaN), snapShift(-0.01)], [0.05, -0.1, 1, -1, 0, 0])
same('an older project', timingOf(undefined), { shift: 0, noGaps: false })
same('kept and read back', [timingOf({ shift: 0.2, noGaps: true }), timingOf({ shift: -1, noGaps: false })], [{ shift: 0.2, noGaps: true }, { shift: -1, noGaps: false }])
same('times are set by hand only with no shift', [0, 0.05, -0.05, 1, -1].map((shift) => handTimesAllowed({ shift, noGaps: true })), [true, false, false, false, false])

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
// The .srt has the shown times. An import takes a file's times as they are and sets the shift to 0, so they show as written: nothing is
// shifted twice, and nothing near an end is clamped.
const file = parseSrt(toSrt(written({ shift: 0.3, noGaps: false })))
same('the SRT has the shown times', file.map((c) => [ms(c.start), ms(c.end)]), [[1200, 2200], [4200, 5300]])
for (const list of [file, [{ start: 0.1, end: 0.4 }, { start: 5.9, end: 7.5 }]]) {
  same('an imported file shows as written', cueShow([], { shift: 0, noGaps: false }, 6).times(list).map((c) => [ms(c.start), ms(c.end)]), list.map((c) => [ms(c.start), ms(c.end)]))
}

// ---- random editing: the same sequence with the settings changed anywhere in it and with none. Times are set by hand (add here, start or end
// here, a dragged edge: the editor's own code, EditorTabs.addHere and Editor.cueEdgeHere) only with no shift; typing, split (at a word or
// at the playhead), join, delete, bleep and the settings at any time. The stored lines, their masked text, warnings and what is written to
// the export never differ.
{
  const NAMES = ['כהן', 'לוי', 'דוד', 'שרה', 'מלך', 'גדול', 'בית', 'ספר']
  const count = { hand: 0, refused: 0, playhead: 0, masked: 0, warned: 0, split: 0, join: 0 }
  let seed = 7
  const rnd = () => (seed = (seed * 48271) % 2147483647) / 2147483647
  const ri = (n) => Math.floor(rnd() * n), pick = (l) => l[ri(l.length)]
  const step = () => (rnd() < 0.3 ? 0 : (ri(41) - 20) / 20)
  for (let run = 0; run < 400; run++) {
    const words = []
    let t0 = 0.3 + rnd()
    for (let i = 0, n = 3 + ri(7); i < n; i++) {
      const len = 0.15 + rnd() * 0.5
      words.push({ text: ' ' + pick(NAMES), start: +t0.toFixed(2), end: +(t0 + len).toFixed(2) })
      t0 += len + (rnd() < 0.5 ? 0.05 : rnd() * 1.8)
    }
    const end = t0 + 2
    const cuts = rnd() < 0.3 ? [[+(rnd() * t0).toFixed(2), 0]].map(([a]) => [a, a + 0.2 + rnd()]) : []
    const cm = new CutMap(cuts)
    const word = (k) => words[k].text.trim()
    const lines = []
    let id = 1
    for (let i = 0; i < words.length;) {
      const n = 1 + ri(2), wi = [i, i + 1].slice(0, n).filter((k) => k < words.length)
      i += n
      if (rnd() < 0.6) lines.push({ id: id++, start: Math.max(lines.length ? lines[lines.length - 1].end : 0, words[wi[0]].start - 0.1), end: words[wi[wi.length - 1]].end, text: wi.map(word).join(' '), wi })
    }
    const bleeped = new Set(words.map((_, k) => k).filter(() => rnd() < 0.3))
    if (!bleeped.size) bleeped.add(ri(words.length))
    // p: with the settings; r: the same edits with none. Each has its own words and lines.
    const project = () => { const w = words.map((x) => ({ ...x })); if (cuts.length) S.setWordCuts(w, cm); return { words: w, cues: lines.map((c) => ({ ...c, wi: [...c.wi] })), bleeped: new Set(bleeped), timing: { shift: 0, noGaps: false } } }
    const p = project(), r = project()
    const sorted = (l) => [...l].sort((a, b) => a.start - b.start)
    const stored = (q) => sorted(q.cues).map((c) => [ms(c.start), ms(c.end), c.text, c.wi ?? []])
    const looks = (q) => {
      const orph = S.orphansOf(q.cues, q.bleeped, q.words)
      return sorted(q.cues).map((c) => [maskCue(c, q.words, q.bleeped, orph), maskWarning(c, q.words, q.bleeped, orph)])
    }
    const exported = (q, timing) => {
      const orph = S.orphansOf(q.cues, q.bleeped, q.words)
      return atShownTimes(dropCutWords(q.cues, cm, q.words, (c) => maskCue(c, q.words, q.bleeped, orph)), q.cues, q.words, cuts, timing, end).map((c) => [c.text, c.wi ?? []])
    }
    const log = []
    for (let q = 0, n = 5 + ri(12); q < n; q++) {
      const op = pick(['add', 'add', 'type', 'type', 'edge', 'edge', 'split', 'playhead', 'playhead', 'join', 'delete', 'bleep', 'shift', 'shift', 'gaps'])
      const at = +(rnd() * end).toFixed(3), i = p.cues.length ? ri(p.cues.length) : -1
      const of = (s) => (i < 0 ? null : sorted(s.cues)[i])
      // The same change to both ([s] is p or r, [c] the line it is made on).
      const both = (f) => { for (const s of [p, r]) f(s, of(s)) }
      const put = (s, c, ...to) => { s.cues = sorted(s.cues.flatMap((x) => (x === c ? to : [x]))) }
      log.push([op, at, i, p.timing.shift])
      if (op === 'shift') p.timing = { ...p.timing, shift: step() }
      else if (op === 'gaps') p.timing = { ...p.timing, noGaps: !p.timing.noGaps }
      else if (op === 'bleep') { const k = ri(words.length); both((s) => { if (!s.bleeped.delete(k)) s.bleeped.add(k) }) }
      else if (op === 'add' || op === 'edge') {
        if (!handTimesAllowed(p.timing)) { count.refused++; continue }
        count.hand++
        if (op === 'add') both((s) => {
          if (s.cues.some((c) => at >= c.start && at < c.end)) return
          const next = sorted(s.cues).find((c) => c.start > at)
          const to = Math.min(at + 2, next ? next.start : at + 2)
          if (to - at < 0.3) return
          s.cues = sorted([...s.cues, { id: id++, start: at, end: to, text: '', wi: handWords(s.cues, s.words, at, to) }])
        })
        else if (i >= 0) {
          const start = rnd() < 0.5, to = Math.max(0, (start ? of(p).start : of(p).end) + (rnd() - 0.6) * 2)
          both((s, c) => { const [lo, hi] = S.cueRoom(s.cues, c, end); put(s, c, S.retimeCue(c, start, to, lo, hi)) })
        }
      } else if (i < 0) continue
      else if (op === 'type') {
        const said = () => (rnd() < 0.7 ? word(pick([...p.bleeped, ri(words.length)])) : pick(['קאן', 'כאהן', 'תודה', 'משהו']))
        const text = Array.from({ length: 1 + ri(2) }, said).join(' ')
        both((s, c) => put(s, c, { ...c, text }))
      } else if (op === 'delete') both((s, c) => put(s, c))
      else if (op === 'split') {
        const space = of(p).text.indexOf(' ')
        if (space < 0) continue
        both((s, c) => { const two = S.splitCue(c, space, s.words, s.bleeped, S.orphansOf(s.cues, s.bleeped, s.words)); if (two) { put(s, c, ...two); if (s === p) count.split++ } })
      } else if (op === 'playhead') {
        // The playhead inside the line: the same place in it, on screen with the settings and as stored without.
        const c = of(p)
        const view = cueShow(cuts, p.timing, end)
        const place = c.start + rnd() * (c.end - c.start)
        const back = view.stored(view.point(place))
        // (Not a place inside a cut, or one the shift takes before the video's start: nothing shows there.)
        if (Math.abs(back - place) > 2e-6) continue
        count.playhead++
        both((s, c2) => { const two = S.splitCueAtTime(c2, s === p ? back : place, s.words, s.bleeped, S.orphansOf(s.cues, s.bleeped, s.words)); if (two) put(s, c2, ...two) })
      } else if (op === 'join') {
        if (i + 1 >= p.cues.length) continue
        count.join++
        both((s, c) => { const b = sorted(s.cues)[i + 1]; s.cues = sorted(s.cues.filter((x) => x !== b).map((x) => (x === c ? S.mergeCues(c, b) : x))) })
      }
      const why = () => JSON.stringify({ run, words, cuts, log, timing: p.timing, got: stored(p), want: stored(r) })
      if (JSON.stringify(stored(p)) !== JSON.stringify(stored(r))) fail('the settings changed what is stored: ' + why())
      const got = looks(p)
      if (JSON.stringify(got) !== JSON.stringify(looks(r))) fail('the settings changed what is masked or warned about: ' + why())
      if (JSON.stringify(exported(p, p.timing)) !== JSON.stringify(exported(r, r.timing))) fail('the settings changed what is exported: ' + why())
    }
    // At every value of both settings, typed and hand-made lines included.
    const plain = JSON.stringify(exported(r, r.timing)), shown = JSON.stringify(looks(r))
    for (const [, warn] of looks(p)) if (warn) count.warned++
    for (const [text] of looks(p)) if (text.includes('****')) count.masked++
    for (let s = -20; s <= 20; s += run % 4 ? 5 : 1) {
      for (const noGaps of [false, true]) {
        if (JSON.stringify(exported(p, { shift: s / 20, noGaps })) !== plain) fail(`the export at ${s / 20}, no gaps ${noGaps}: ${JSON.stringify({ run, words, log })}`)
        if (JSON.stringify(looks(p)) !== shown) fail(`masking after showing at ${s / 20}: ${JSON.stringify({ run, words, log })}`)
      }
    }
  }
  if (count.hand < 300 || count.refused < 300 || count.playhead < 150 || count.masked < 100 || count.warned < 20 || count.split < 20 || count.join < 100) fail('the random editing did not test much: ' + JSON.stringify(count))
}
// ---- every effect draws every subtitle that shows: at any shift, with and without "no gaps", also the ones a shift squeezes against an end of
// the video (speech running to the end, one word each). Word times stay in order and inside their subtitle, the first one with it.
{
  const { drawCue, cueWordTimes } = lib('subrender.ts')
  const { DEFAULT_SUB_STYLE } = lib('substyle.ts')
  const EFFECTS = ['none', 'fade', 'pop', 'highlight', 'wordBox', 'oneWord', 'typewriter', 'slideUp', 'zoom', 'rotate', 'glitch', 'flicker', 'letters', 'wordPop', 'wordFade', 'activeZoom', 'bounce', 'shake', 'typing']
  // A canvas that only counts the text drawn where it can be seen.
  let seen = 0
  const alphas = []
  const ctx = {
    globalAlpha: 1,
    measureText: (x) => ({ width: x.length * 20 }),
    save() { alphas.push(this.globalAlpha) }, restore() { this.globalAlpha = alphas.pop() ?? 1 },
    fillText() { if (this.globalAlpha > 0.01) seen++ },
  }
  for (const f of ['strokeText', 'translate', 'rotate', 'scale', 'beginPath', 'closePath', 'moveTo', 'lineTo', 'arcTo', 'quadraticCurveTo', 'roundRect', 'rect', 'clip', 'fill', 'stroke', 'fillRect']) ctx[f] = () => {}
  let seed = 3
  const rnd = () => (seed = (seed * 48271) % 2147483647) / 2147483647
  let squeezed = 0
  for (let run = 0; run < 40; run++) {
    const words = []
    let t = rnd() * (run % 4 ? 2 : 0.05)
    for (let i = 0, n = 2 + Math.floor(rnd() * 9); i < n; i++) {
      const len = 0.1 + rnd() * 0.5
      words.push({ text: ' מילה' + i, start: +t.toFixed(2), end: +(t + len).toFixed(2) })
      t += len + (rnd() < 0.6 ? 0.02 : rnd() * 1.2)
    }
    const videoEnd = words[words.length - 1].end + (run % 3 ? 0 : rnd())
    const cues = S.wordsToCues(words, run % 2 ? 1 : 1 + Math.floor(rnd() * 4), 0, videoEnd)
    const cuts = run % 5 === 4 ? [[videoEnd * 0.4, videoEnd * 0.4 + 0.3 + rnd()]] : []
    const cm = new CutMap(cuts)
    // The source time at [k] of the cut video.
    const source = (k) => cuts.reduce((x, [a, b]) => (x >= a ? x + b - a : x), k)
    for (let step = -20; step <= 20; step++) {
      for (const noGaps of [false, true]) {
        const view = cueShow(cuts, { shift: step / 20, noGaps }, videoEnd)
        const at = view.times(cues)
        cues.forEach((c, i) => {
          const s = at[i]
          if (!(cm.kept(c.start, c.end) > 0.001)) return
          const said = cueWordTimes(c.text, c.wi, words, c.start, c.end)
          if (!said) fail('no word times: ' + JSON.stringify(c))
          const times = view.words(said, s)
          const why = () => JSON.stringify({ words, cues, cuts, videoEnd, shift: step / 20, noGaps, cue: c, shown: s, times })
          if (Math.abs(times[0] - s.start) > 0.0011) fail('the first word does not show with its subtitle: ' + why())
          if (times.some((x, k) => (k && x < times[k - 1] - 1e-6) || x < s.start - 0.0011 || x > s.sayEnd + 1e-6)) fail('word times out of order or outside: ' + why())
          if (step && Math.abs(s.start - view.point(c.start)) > 0.001) squeezed++
          const from = cm.out(s.start), to = cm.out(s.end)
          for (const effect of EFFECTS) {
            seen = 0
            for (const f of [0.5, 0.95, 0.25, 0.75]) {
              ctx.globalAlpha = 1
              drawCue(ctx, [c.text], s.start, s.end, source(from + f * (to - from)), { ...DEFAULT_SUB_STYLE, effect }, 1000, 1000, [times], s.sayEnd)
              if (seen) break
            }
            if (!seen) fail(`nothing drawn with ${effect}: ` + why())
          }
        })
      }
    }
  }
  if (squeezed < 500) fail('few squeezed subtitles: ' + squeezed)
}
console.log('PASS')
