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
const { maskCue, maskWarning, handWords, orphansOf, retimeCue, cueRoom, splitCue, mergeCues, seenOnScreen, setMoved, setWordCuts, dropCutWords, toSrt, parseSrt, bleepRanges, MIN_CUE } = lib('subtitles.ts')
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
same('used once, it stays marked', [timingOf({ shift: 0.2, noGaps: false }), timingOf({ shift: 0, noGaps: false, moved: true })], [{ shift: 0.2, noGaps: false, moved: true }, { shift: 0, noGaps: false, moved: true }])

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
// ---- privacy: a line typed or retimed by hand, shown over a bleeped word at any shift. The editor's two ways of making such a line
// (EditorTabs.addHere, Editor.retimed), at the playhead [at]; what it then shows and whether the export asks first (maskWarned).
{
  const W = (text, start, end) => ({ text: ' ' + text, start, end })
  const END = 20
  const viewOf = (t, cuts = []) => cueShow(cuts, t, END)
  // (As the editor does once a shift or "no gaps" was set in the project.)
  const moved = (words) => { setMoved(words, true); return words }
  const inOrder = (list) => [...list].sort((a, b) => a.start - b.start)
  const addHere = (cues, words, t, at, text, cuts) => {
    const view = viewOf(t, cuts)
    const from = Math.min(view.stored(at), view.latestStart(0.4))
    if (cues.some((c) => from >= c.start && from < c.end)) return null
    const next = inOrder(cues).find((c) => c.start > from)
    const end = Math.min(from + 2, next ? next.start : from + 2)
    if (end - from < 0.3) return null
    const line = { id: 99, start: from, end, text, wi: handWords(cues, words, from, end) }
    const seen = seenOnScreen(cues, words, line, view.times)
    return seen ? { ...line, seen } : line
  }
  const retimed = (cues, c, t, start, at) => {
    const view = viewOf(t)
    const [lo, hi] = cueRoom(cues, c, Math.max(view.latestEnd(), c.start + MIN_CUE))
    const to = view.stored(at, !start)
    return retimeCue(c, start, start ? Math.min(to, view.latestStart(MIN_CUE)) : to, lo, hi)
  }
  const look = (line, cues, words, bleeped) => {
    const all = inOrder([...cues.filter((c) => c.id !== line.id), line])
    const orph = orphansOf(all, bleeped)
    const text = maskCue(line, words, bleeped, orph)
    return { text, masked: text.includes('****'), warn: maskWarning(line, words, bleeped, orph), all, orph }
  }
  const SHIFTS = []
  for (let step = -20; step <= 20; step += 2) for (const noGaps of [false, true]) SHIFTS.push({ shift: step / 20, noGaps })

  // The reported cases: typed (a respelling, or the word itself) over a bleeped word whose subtitle was deleted, then the shift changed.
  const around = [{ id: 1, start: 0.9, end: 1.4, text: 'אחת', wi: [0] }, { id: 3, start: 8.9, end: 9.4, text: 'שלוש', wi: null }]
  const cases = [
    { name: 'under its start', words: [W('אחת', 1, 1.4), W('כהן', 5, 5.25), W('שלוש', 9, 9.4)], text: 'קאן' },
    { name: 'later in the line', words: [W('אחת', 1, 1.4), W('כהן', 6.4, 6.7), W('שלוש', 9, 9.4)], text: 'קאן' },
    { name: 'a namesake said unbleeped', words: [W('אחת', 1, 1.4), W('כהן', 5, 5.25), W('כהן', 6.2, 6.5), W('שלוש', 9, 9.4)], text: 'כהן' },
  ]
  for (const c of cases) {
    const bleeped = new Set([1]), cues = [around[0], { ...around[1], wi: [c.words.length - 1] }]
    for (const made of SHIFTS) {
      const line = addHere(cues, c.words, made, 5, c.text)
      moved(c.words)
      const got = look(line, cues, c.words, bleeped)
      if (!got.masked && !got.warn) fail(`${c.name}: readable, made at ${JSON.stringify(made)}: ${JSON.stringify([line, got.text])}`)
    }
  }

  // A respelling typed into a line added over the bleeped word is masked (not only warned about), whatever shift it was added at, and
  // stays so when the timing is changed, or taken off, and after the project is saved and read back.
  for (const [text, at] of [['קאן', 4], ['כהן', 4], ['כאהן', 4]]) {
    for (const shift of [-1, -0.5, -0.3, 0, 0.5, 0.7, 1]) {
      for (const noGaps of [false, true]) {
        const words = [W('אחת', 0.5, 0.9), W('כהן', 4, 4.25), W('שלוש', 8, 8.4)], bleeped = new Set([1])
        const cues = [{ id: 1, start: 0.4, end: 0.9, text: 'אחת', wi: [0] }, { id: 3, start: 7.9, end: 8.4, text: 'שלוש', wi: [2] }]
        if (shift || noGaps) moved(words)
        const line = JSON.parse(JSON.stringify(addHere(cues, words, { shift, noGaps }, at, text)))
        const why = `${text} added at ${shift}, no gaps ${noGaps}: ${JSON.stringify(line)}`
        if (look(line, cues, words, bleeped).text !== '****') fail('not masked: ' + why)
        for (const later of SHIFTS) if (look({ ...line }, cues, moved(words), bleeped).text !== '****') fail('not masked after ' + JSON.stringify(later) + ': ' + why)
        // Retimed afterwards, joined with its neighbour: still hidden.
        const near = retimed(inOrder([...cues, line]), line, { shift, noGaps }, true, 3)
        if (look(near, cues, words, bleeped).text !== '****') fail('not masked once retimed: ' + why)
        if (!look(mergeCues(near, cues[1]), [cues[0]], words, bleeped).text.startsWith('**** ')) fail('not masked once merged: ' + why)
      }
    }
  }
  // Typed as two words, then split: the respelled half stays hidden, or it is not split.
  for (const shift of [-0.5, 0, 0.7]) {
    const words = moved([W('כהן', 4, 4.25), W('טוב', 4.3, 4.6)]), bleeped = new Set([0])
    const line = addHere([], words, { shift, noGaps: false }, 4, 'קאן טוב')
    const parts = splitCue(line, 3, words, bleeped, orphansOf([line], bleeped))
    if (parts && maskCue(parts[0], words, bleeped, orphansOf(parts, bleeped)) !== '****') fail('a half shows the word: ' + JSON.stringify(parts))
  }
  // With no bleeped word nearby a shift changes neither the words the highlight is timed by nor the text, also once one is bleeped far away.
  for (const t of SHIFTS) {
    const words = moved([W('אחת', 0.5, 0.9), W('שתיים', 4, 4.4), W('שלוש', 4.5, 4.9), W('כהן', 14, 14.4)])
    const cues = [{ id: 1, start: 0.4, end: 0.9, text: 'אחת', wi: [0] }]
    const line = addHere(cues, words, t, 4, 'שלום לכולם')
    const plain = handWords(cues, words, line.start, line.end)
    if (JSON.stringify(line.wi) !== JSON.stringify(plain)) fail('the words the highlight goes by changed: ' + JSON.stringify([t, line, plain]))
    for (const bleeped of [new Set(), new Set([3])]) {
      const got = look(line, cues, words, bleeped)
      if (got.masked || got.warn) fail('a false masking or warning: ' + JSON.stringify([t, line, got.text]))
    }
  }

  // "Start here" pulling a hand-made line back over a bleeped word.
  {
    const words = moved([W('אחת', 1, 1.4), W('כהן', 4, 4.25)])
    const cues = [{ id: 1, start: 0.9, end: 1.4, text: 'אחת', wi: [0] }]
    for (const t of SHIFTS) {
      const line = { id: 99, start: 6, end: 8, text: 'קאן', wi: [] }
      const moved = retimed(inOrder([...cues, line]), line, t, true, 3.9)
      const got = look(moved, cues, words, new Set([1]))
      if (!got.masked && !got.warn) fail(`start here at ${JSON.stringify(t)}: ${JSON.stringify([moved, got.text])}`)
    }
  }

  // A cut between the word and the line's stored time: counted in the cut video, the word is still within reach.
  {
    const words = moved([W('אחת', 1, 1.4), W('כהן', 5, 5.25)]), cues = [{ id: 1, start: 0.9, end: 1.4, text: 'אחת', wi: [0] }]
    const cuts = [[5.3, 9]]
    setWordCuts(words, new CutMap(cuts))
    const line = addHere(cues, words, { shift: -0.5, noGaps: false }, 5.1, 'קאן', cuts)
    const got = look(line, cues, words, new Set([1]))
    if (!(line.start >= 9) || (!got.masked && !got.warn)) fail('across a cut: ' + JSON.stringify([line, got.text]))
  }

  // Random videos. A line is typed (and maybe retimed) under one timing, then the timing is changed: wherever it shows over a bleeped word
  // that no subtitle holds, it is masked or warned about, as a line made there with no shift is.
  const names = ['כהן', 'לוי', 'דוד', 'שרה', 'מלך', 'גדול', 'בית', 'ספר']
  let checked = 0
  for (let run = 0; run < 1500; run++) {
    const words = moved([])
    let t0 = rnd()
    for (let i = 0, n = 3 + Math.floor(rnd() * 8); i < n; i++) {
      const len = 0.15 + rnd() * 0.5
      words.push(W(names[Math.floor(rnd() * names.length)], t0, t0 + len))
      t0 += len + (rnd() < 0.5 ? 0.05 : rnd() * 1.5)
    }
    // Recognized lines of 1 or 2 words; some of them deleted.
    const cues = []
    for (let i = 0; i < words.length;) {
      const n = 1 + Math.floor(rnd() * 2), wi = [i, i + 1].slice(0, n).filter((k) => k < words.length)
      if (rnd() < 0.6) cues.push({ id: cues.length + 1, start: Math.max(0, words[wi[0]].start - 0.1), end: words[wi[wi.length - 1]].end, text: wi.map((k) => words[k].text.trim()).join(' '), wi })
      i += n
    }
    const bleeped = new Set(words.map((_, k) => k).filter(() => rnd() < 0.3))
    if (!bleeped.size) bleeped.add(Math.floor(rnd() * words.length))
    const made = SHIFTS[Math.floor(rnd() * SHIFTS.length)]
    const said = words[[...bleeped][0]].text.trim()
    const text = [said, said.slice(0, -1) + 'ם', 'קאן', names[Math.floor(rnd() * names.length)]][Math.floor(rnd() * 4)]
    let line = addHere(cues, words, made, rnd() * t0, text)
    if (!line) continue
    if (rnd() < 0.4) line = retimed(inOrder([...cues, line]), line, made, rnd() < 0.5, rnd() * t0)
    const got = look(line, cues, words, bleeped)
    const i = got.all.indexOf(line)
    for (const t of SHIFTS) {
      const view = viewOf(t), at = view.times(got.all)
      const under = got.orph.filter((k) => words[k].start < at[i].end && words[k].end > at[i].start)
      if (!under.length) continue
      checked++
      const why = () => JSON.stringify({ words, cues, bleeped: [...bleeped], line, made, t, shown: at[i], under, got: [got.text, got.warn] })
      // The same screen with no shift: every line stored where it now shows.
      const there = got.all.map((c, k) => ({ ...c, start: at[k].start, end: at[k].end }))
      const ref = { ...there[i], wi: handWords(there.filter((_, k) => k !== i), words, there[i].start, there[i].end) }
      const want = look(ref, there.filter((_, k) => k !== i), words, bleeped)
      // (A line whose text is its own words, one for one, was not typed into.)
      const own = line.wi.length > 0 && line.text === line.wi.map((k) => words[k].text.trim()).join(' ')
      if (!own && (want.masked || want.warn) && !got.masked && !got.warn) fail('shown here, readable with no warning: ' + why())
      // A token that says the word shown under it is hidden, or warned about.
      if (under.some((k) => words[k].text.trim() === text) && !got.masked && !got.warn) fail('the word itself shows: ' + why())
    }
    // Recognized lines nobody typed into get no new warning from a deleted neighbour, and with nothing bleeped nothing is masked.
    for (const c of cues) {
      if (c.wi.some((k) => bleeped.has(k))) continue
      if (maskWarning(c, words, bleeped, got.orph)) fail('a warning on an untouched line: ' + JSON.stringify({ words, cues, bleeped: [...bleeped], c }))
      if (maskCue(c, words, new Set(), []) !== c.text) fail('masked with nothing bleeped')
    }
    // A split never shows what the whole hid.
    if (line.text.includes(' ') || cues.some((c) => c.text.includes(' '))) {
      for (const c of got.all) {
        if (!c.text.includes(' ')) continue
        const was = maskCue(c, words, bleeped, got.orph)
        const parts = splitCue(c, c.text.indexOf(' '), words, bleeped, got.orph)
        if (!parts) continue
        const after = got.all.flatMap((x) => (x === c ? parts : [x])), o = orphansOf(after, bleeped)
        const now = parts.map((x) => maskCue(x, words, bleeped, o)).join(' ').split(' ')
        if (was.split(' ').some((x, p) => x.includes('****') && !now[p].includes('****'))) fail('a split showed a hidden word: ' + JSON.stringify({ words, cues, c, was, now }))
      }
    }
  }
  if (checked < 2000) fail(`the property test did not test much: ${checked}`)

  // The timing decides nothing until it was used: then what was masked or warned about still is (only more).
  for (let run = 0; run < 600; run++) {
    const words = []
    let t0 = rnd()
    for (let i = 0; i < 6; i++) { const len = 0.2 + rnd() * 0.4; words.push(W(names[Math.floor(rnd() * names.length)], t0, t0 + len)); t0 += len + rnd() }
    const bleeped = new Set([Math.floor(rnd() * 6)]), k = Math.floor(rnd() * 5)
    const line = { id: 1, start: words[k].start, end: words[k + 1].end, text: [words[k].text.trim(), words[[...bleeped][0]].text.trim(), 'קאן'][Math.floor(rnd() * 3)], wi: rnd() < 0.5 ? [k] : [] }
    const before = look(line, [], words, bleeped)
    moved(words)
    const after = look({ ...line }, [], words, bleeped)
    if (before.warn && !after.warn) fail('a warning lost')
    if (before.text.split(' ').some((x, p) => x.includes('****') && !after.text.split(' ')[p].includes('****'))) fail('a masked word shows once the timing was used')
  }

  // A line made or retimed near either end of the video is still in it at any shift, and after the shift is taken off.
  for (const shift of [-1, -0.5, 0, 0.5, 1]) {
    const t = { shift, noGaps: false }
    for (const at of [0, 0.2, END - 0.6, END - 0.1]) {
      const line = addHere([], [], t, at, 'טקסט')
      for (const c of [line, retimed([line], line, t, true, END - 0.1), retimed([line], line, t, false, END), retimed([line], line, t, false, 0)]) {
        if (!(c.end > c.start && c.start >= 0 && c.start < END)) fail(`outside the video at ${shift}, at ${at}: ${JSON.stringify(c)}`)
        for (const other of [-1, 0, 1]) {
          const [s] = viewOf({ shift: other, noGaps: false }).times([c])
          if (!(s.end > s.start && s.start < END)) fail(`gone at shift ${other} (made at ${shift}, at ${at}): ${JSON.stringify([c, s])}`)
        }
      }
      // The end can be dragged to the video's end as it is shown.
      const [s] = viewOf(t).times([retimed([line], line, t, false, END)])
      if (shift <= 0 && Math.abs(s.end - END) > 1e-6) fail(`the end stops short of the video's end at ${shift}: ${JSON.stringify(s)}`)
    }
  }
}
console.log('PASS')
