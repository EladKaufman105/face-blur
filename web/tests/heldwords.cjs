// A retime ("Start here", "End here", a dragged edge) keeps a subtitle's words. One that is no longer said while the line is on screen, and that
// its text doesn't show, must not stay that line's alone: a subtitle over the word masks it or warns, as if the first line had been short from the
// start. Part 1: the reported case and its neighbours. Part 2: seeded random edits of 2-4 hand-made lines among generated ones. Pure: no browser.
// Run: node tests/heldwords.cjs [rounds] [seed]
const path = require('path'), fs = require('fs'), ts = require('typescript')
const lib = process.env.SUBS_LIB || path.join(__dirname, '../src/lib')
const load = (f) => { const code = ts.transpileModule(fs.readFileSync(f, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText; const m = { exports: {} }; new Function('module', 'exports', 'require', code)(m, m.exports, (n) => (n.startsWith('.') && n.endsWith('.ts') ? load(path.join(path.dirname(f), n)) : {})); return m.exports }
const S = load(path.join(lib, 'subtitles.ts'))
const measure = !!process.env.MEASURE
const fail = (m) => { console.error('FAIL', m); if (!measure) process.exit(1) }
const eq = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }

// ---------------------------------------------------------------- part 1
const WORDS = [{ text: ' שלום', start: 2.2, end: 2.6 }, { text: ' כהן', start: 4.5, end: 4.9 }]
const DUR = 10
let id = 1
// As the editor's "add a subtitle" (EditorTabs.addHere).
const add = (cues, words, at) => {
  if (cues.some((c) => at >= c.start && at < c.end)) throw new Error('no room at ' + at)
  const next = [...cues].sort((a, b) => a.start - b.start).find((c) => c.start > at)
  const end = Math.min(at + 2, next ? next.start : at + 2)
  const c = { id: id++, start: at, end, text: '', wi: S.handWords(cues, words, at, end) }
  return [[...cues, c], c.id]
}
const type = (cues, i, text) => cues.map((c) => (c.id === i ? { ...c, text } : c))
// "Start here", "End here" and a dragged edge all go through retimeCue inside the neighbours.
const retime = (cues, i, start, at) => cues.map((c) => (c.id === i ? S.retimeCue(c, start, at, ...S.cueRoom(cues, c, DUR)) : c))
const by = (cues, i) => cues.find((c) => c.id === i)
// [shown text, warns] of a line.
const see = (cues, i, b, words = WORDS) => { const c = by(cues, i), o = S.orphansOf(cues, b, words); return [S.maskCue(c, words, b, o), S.maskWarning(c, words, b, o)] }
const hidden = (name, cues, i, b, typed = 'קאן', words = WORDS) => { const [m, w] = see(cues, i, b, words); if (m.includes(typed) && !w) fail(`${name}: "${m}" shows with no warning`) }
const clean = (name, cues, i, b, text, words = WORDS) => eq(name, see(cues, i, b, words), [text, false])
const bleep = new Set([1])

// The reported case: add at 3.5, type "שלום", "End here" at 4.2, add at 4.3, type "קאן".
const reported = (b) => {
  let cues, a, c
  ;[cues, a] = add([], WORDS, 3.5)
  cues = type(cues, a, 'שלום')
  cues = retime(cues, a, false, 4.2)
  ;[cues, c] = add(cues, WORDS, 4.3)
  cues = type(cues, c, 'קאן')
  return { cues, a, c, b }
}
{
  const r = reported(bleep)
  eq('reported: second line', see(r.cues, r.c, bleep), ['****', false])
  clean('reported: first line', r.cues, r.a, bleep, 'שלום')
  // Bleeped only after both lines are made: the same.
  const l = reported(new Set())
  eq('bleeped after: second line', see(l.cues, l.c, bleep), ['****', false])
  clean('bleeped after: first line', l.cues, l.a, bleep, 'שלום')
  // As a line that was short from the start.
  let cues, a, c
  ;[cues, a] = add([], WORDS, 3.5)
  cues = retime(type(cues, a, 'שלום'), a, false, 4.2)
  cues = cues.map((x) => ({ ...x, wi: [] }))
  ;[cues, c] = add(cues, WORDS, 4.3)
  eq('same words as short from the start', by(cues, c).wi, by(r.cues, r.c).wi)
  // Saved and opened again (the words are saved with the lines; nothing new is).
  const again = S.migrateCues(JSON.parse(JSON.stringify(r.cues)), WORDS)
  eq('reopened: second line', see(again, r.c, bleep), ['****', false])
  clean('reopened: first line', again, r.a, bleep, 'שלום')
}
// The first line's text typed or changed after it was shortened: it is judged by what it says now.
{
  let { cues, a } = reported(bleep)
  eq('its text is the word', see(type(cues, a, 'כהן'), a, bleep), ['****', false])
  for (const t of ['קאן', 'כאן', 'וכהן', 'גזר', 'שלום קאן']) hidden('the first line says ' + t, type(cues, a, t), a, bleep, t.split(' ').pop())
  // Back over the word: it is that line's again.
  cues = cues.filter((c) => c.id === a)
  eq('dragged back over the word', see(retime(cues, a, false, 5.2), a, bleep), ['****', false])
}
// The second line first somewhere else, then moved onto the word; "Start here" before or after "End here"; the first line moved past the word.
{
  let cues, a, c
  ;[cues, a] = add([], WORDS, 3.5)
  cues = type(cues, a, 'שלום')
  ;[cues, c] = add(cues, WORDS, 6)
  cues = type(cues, c, 'קאן')
  const short = retime(cues, a, false, 4.2)
  hidden('second line moved by "Start here"', retime(short, c, true, 4.3), c, bleep)
  clean('first line beside it', retime(short, c, true, 4.3), a, bleep, 'שלום')
  // The second line added before the first one: it takes the word itself.
  id = 100
  ;[cues, c] = add([], WORDS, 4.3)
  cues = type(cues, c, 'קאן')
  ;[cues, a] = add(cues, WORDS, 3.5)
  eq('second line added first', see(cues, c, bleep), ['****', false])
  clean('first line added second', type(cues, a, 'שלום'), a, bleep, 'שלום')
  // The first line moved past the word (its start dragged to 5.0).
  ;[cues, a] = add([], WORDS, 3.5)
  cues = retime(retime(type(cues, a, 'שלום'), a, false, 6), a, true, 5)
  clean('moved past the word', cues, a, bleep, 'שלום')
  ;[cues, c] = add(cues, WORDS, 4.3)
  hidden('a line where it was', type(cues, c, 'קאן'), c, bleep)
  eq('and it takes the word', by(cues, c).wi, [1])
}
// The first line deleted, split, joined; undo and redo are whole earlier lists, so each state must hold by itself.
{
  const r = reported(bleep)
  const states = [r.cues]
  const del = r.cues.filter((x) => x.id !== r.a); states.push(del)
  hidden('first line deleted', del, r.c, bleep)
  const joined = [S.mergeCues(by(r.cues, r.a), by(r.cues, r.c))]; states.push(joined)
  hidden('joined', joined, r.a, bleep)
  const two = type(r.cues, r.a, 'שלום שלום')
  const parts = S.splitCue(by(two, r.a), 5, WORDS, bleep, S.orphansOf(two, bleep, WORDS))
  if (!parts) fail('the shortened line can not be split')
  else {
    const split = two.flatMap((x) => (x.id === r.a ? parts : [x])); states.push(split)
    eq('split', parts.map((p) => see(split, p.id, bleep)), [['שלום', false], ['שלום', false]])
    eq('split: second line', see(split, r.c, bleep), ['****', false])
  }
  // Undo, redo: the earlier list again gives the same answer.
  eq('undo and redo', see(states[0], r.c, bleep), ['****', false])
}
// An unbleeped word with the same text nearby.
{
  const words = [{ text: ' כהן', start: 2.2, end: 2.6 }, { text: ' כהן', start: 4.5, end: 4.9 }]
  let cues, a, c
  ;[cues, a] = add([], words, 3.5)
  cues = retime(type(cues, a, 'כהן'), a, false, 4.2)
  ;[cues, c] = add(cues, words, 4.3)
  hidden('namesake: second line', type(cues, c, 'קאן'), c, bleep, 'קאן', words)
  // The same with another word of the first line still on screen: it keeps the namesake too (as a recognized line with a short last word).
  const three = [...words, { text: ' שלום', start: 3.6, end: 3.9 }]
  const own = [{ id: 1, start: 3.5, end: 4.2, text: 'שלום כהן', wi: [2, 1] }]
  eq('a line with a word on screen keeps what it shows', S.orphansOf(own, bleep, three), [])
  eq('namesake: the first line stays masked', see(cues, a, bleep, words)[0], '****')
}
console.log('heldwords: cases ok')

// The shared cases (shared/vectors/subs/held.json, run by the app's HeldWordsTest too).
{
  const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/held.json'), 'utf8'))
  for (const c of vec.cases) {
    const b = new Set(c.bleeped), cues = c.lines.map((l, i) => ({ id: i + 1, ...l })), o = S.orphansOf(cues, b, c.words)
    eq('vector ' + c.name, cues.map((x) => [S.maskCue(x, c.words, b, o), S.maskWarning(x, c.words, b, o)]), c.want)
    if (c.added) eq('vector words of a new line: ' + c.name, S.handWords(cues, c.words, c.added.start, c.added.end), c.added.wi)
  }
  console.log('heldwords: ' + vec.cases.length + ' shared vectors ok')
}

// ---------------------------------------------------------------- part 2
{
  const rounds = Number(process.argv[2] || 3000)
  let seed = Number(process.argv[3] || 20261228) >>> 0
  const rnd = () => { seed = (seed + 0x6D2B79F5) >>> 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
  // Made-up lines. [word, respellings]: the first respellings are near the word, the last one far (only the word's place gives it away).
  const VOCAB = [['כהן', ['כהנ', 'וכהן', 'קאן']], ['דני', ['דאני', 'דניי', 'תאני']], ['תפוז', ['תפוס', 'טפוז', 'דבוס']], ['שלום', []], ['מחר', []], ['בית', []], ['ענן', []], ['לא', []], ['כן', []]]
  const OTHER = ['חתול', 'גזר', 'מנורה', 'אופק']
  const stats = { steps: 0, typed: 0, judged: 0, leaks: 0, leakKinds: {}, far: 0, farHit: 0 }
  const examples = {}
  for (let round = 0; round < rounds; round++) {
    const r0 = seed
    const words = []
    let t = 0.4
    const n = 6 + Math.floor(rnd() * 8)
    for (let k = 0; k < n; k++) { t += 0.05 + (rnd() < 0.3 ? 0.6 + rnd() * 1.5 : rnd() * 0.3); const len = 0.2 + rnd() * 0.3; words.push({ text: ' ' + VOCAB[Math.floor(rnd() * VOCAB.length)][0], start: +t.toFixed(3), end: +(t + len).toFixed(3) }); t += len }
    const dur = t + 3
    let b = new Set()
    for (let k = 0; k < n; k++) if (rnd() < 0.15) b.add(k)
    // Generated subtitles, with 2 to 4 of them taken out to make room for hand-made ones.
    let cues = S.wordsToCues(words, 1 + Math.floor(rnd() * 3))
    const out = 2 + Math.floor(rnd() * 3)
    for (let i = 0; i < out && cues.length; i++) cues.splice(Math.floor(rnd() * cues.length), 1)
    const hand = new Set()
    const stack = [], log = []
    const orig = new Map(cues.map((c) => [c.id, c]))
    const check = () => {
      const orph = S.orphansOf(cues, b, words)
      for (const c of cues) {
        const m = S.maskCue(c, words, b, orph), warn = S.maskWarning(c, words, b, orph)
        const near = [...b].some((k) => words[k].start < c.end + 1 && words[k].end > c.start - 1)
        const said = [...b].filter((k) => words[k].start < c.end && words[k].end > c.start)
        // Nothing bleeped is near: how often anything is hidden or asked about.
        if (hand.has(c.id) && c.text && !near) { stats.far++; if (warn || m !== c.text) stats.farHit++ }
        if (warn) continue
        const shown = new Set(m.split(/\s+/))
        for (const k of said) {
          stats.judged++
          const w = words[k].text.trim()
          const forms = [w, ...VOCAB.find((v) => v[0] === w)[1]]
          // The word typed, or a respelling of it, is readable in a line on screen while it is said (unless it is, as typed, an unbleeped
          // word that the line holds or that is said while it is on screen).
          const bad = forms.filter((f) => shown.has(f) && !words.some((x, j) => !b.has(j) && x.text.trim() === f && (c.wi.includes(j) || (x.start < c.end && x.end > c.start))))
          if (!bad.length) continue
          const f = bad[0]
          const kind = (f === w ? 'exact' : forms.indexOf(f) === forms.length - 1 ? 'far respelling' : 'near respelling') + (c.wi.includes(k) ? ', holds the word' : cues.some((x) => x.id !== c.id && x.wi.includes(k) && x.start < words[k].end && x.end > words[k].start) ? ', another line on screen holds it' : cues.some((x) => x.id !== c.id && x.wi.includes(k)) ? ', another line off screen holds it' : ', no line holds it') + (c.wi.length ? '' : ', line without words')
          stats.leaks++
          stats.leakKinds[kind] = (stats.leakKinds[kind] || 0) + 1
          if (!examples[kind] || log.length < examples[kind].log.length) examples[kind] = { round, f, w, k, line: { start: c.start, end: c.end, text: c.text, wi: c.wi }, words: words.map((x, j) => [x.text.trim(), x.start, x.end, b.has(j)]), cues: cues.map((x) => [x.id, x.start, x.end, x.text, x.wi]), log: log.slice() }
        }
      }
    }
    for (let step = 0; step < 16; step++) {
      // (All draws up front, so that a run with another version of the rules takes the same edits.)
      const r = rnd(), p1 = rnd(), p2 = rnd(), p3 = rnd(), p4 = rnd()
      const sorted = [...cues].sort((x, y) => x.start - y.start)
      const c = sorted[Math.floor(p1 * sorted.length)]
      const mine = sorted.filter((x) => hand.has(x.id))
      const h = mine[Math.floor(p1 * mine.length)]
      const save = () => stack.push([cues, b])
      stats.steps++
      if (r < 0.2) {
        // Add: at the playhead, often a little before or inside a bleeped word.
        const ks = [...b]
        const at = +Math.max(0, ks.length && p2 < 0.7 ? words[ks[Math.floor(p3 * ks.length)]].start - 1.2 + p4 * 1.5 : p3 * (dur - 1)).toFixed(3)
        if (hand.size >= 4 && mine.length >= 4) continue
        if (cues.some((x) => at >= x.start && at < x.end)) continue
        const next = sorted.find((x) => x.start > at)
        const end = Math.min(at + 2, next ? next.start : at + 2)
        if (end - at < 0.3) continue
        const nc = { id: 100000 + round * 100 + step, start: at, end, text: '', wi: S.handWords(cues, words, at, end) }
        save(); hand.add(nc.id); cues = [...cues, nc]; log.push(['add', nc.id, at, end])
      } else if (r < 0.45) {
        // Type in a hand-made line: a word said near it (as said or respelled), or something unrelated.
        if (!h) continue
        const nearby = words.filter((w) => w.start < h.end + 0.8 && w.end > h.start - 0.8)
        const w = nearby[Math.floor(p2 * nearby.length)]
        let tk = OTHER[Math.floor(p4 * OTHER.length)]
        if (w && p3 < 0.4) tk = w.text.trim()
        else if (w && p3 < 0.75) { const f = VOCAB.find((v) => v[0] === w.text.trim())[1]; if (f.length) tk = f[Math.floor(p4 * f.length)] }
        const text = h.text && p4 < 0.3 ? h.text + ' ' + tk : tk
        save(); cues = cues.map((x) => (x.id === h.id ? { ...x, text } : x)); stats.typed++; log.push(['type', h.id, text])
      } else if (r < 0.65) {
        // Retime: "Start here", "End here" or a dragged edge, mostly of a hand-made line.
        const x = p4 < 0.8 ? h : c
        if (!x) continue
        const [lo, hi] = S.cueRoom(cues, x, dur), start = p2 < 0.5, at = +((start ? x.start : x.end) + (p3 - 0.5) * 3).toFixed(3)
        save(); cues = cues.map((y) => (y.id === x.id ? S.retimeCue(y, start, at, lo, hi) : y)); log.push(['retime', x.id, start, at])
      } else if (r < 0.72) {
        if (!c) continue
        const parts = S.splitCueAtTime(c, c.start + p2 * (c.end - c.start), words, b, S.orphansOf(cues, b, words))
        if (!parts) continue
        save(); if (hand.has(c.id)) { parts[1] = { ...parts[1], id: 500000 + round * 100 + step }; hand.add(parts[1].id) }
        cues = cues.flatMap((x) => (x.id === c.id ? parts : [x])); log.push(['split', c.id])
      } else if (r < 0.78) {
        const i = sorted.indexOf(c), nx = sorted[i + 1]
        if (!c || !nx) continue
        save(); if (hand.has(nx.id)) hand.add(c.id)
        cues = cues.filter((x) => x.id !== nx.id).map((x) => (x.id === c.id ? S.mergeCues(c, nx) : x)); log.push(['join', c.id, nx.id])
      } else if (r < 0.85) {
        if (!c) continue
        save(); cues = cues.filter((x) => x.id !== c.id); log.push(['delete', c.id])
      } else if (r < 0.92) {
        const k = Math.floor(p2 * n)
        save(); b = new Set(b); if (b.has(k)) b.delete(k); else b.add(k); log.push(['bleep', k])
      } else {
        const s = stack.pop()
        if (!s) continue
        cues = s[0]; b = s[1]; log.push(['undo'])
      }
      check()
    }
  }
  console.log('heldwords random:', JSON.stringify(stats))
  // The one thing left is a respelling two letters off a short word ("תאני" for "דני"): where the line does not hold the word by its place, the
  // rule for respellings has never seen it (before this test's rule too). Everything else must be hidden or asked about.
  const bad = Object.keys(stats.leakKinds).filter((k) => !k.startsWith('far respelling'))
  if (bad.length) fail('readable with no warning: ' + bad.join('; ') + ' ' + JSON.stringify(examples[bad[0]]))
  if (stats.leaks > rounds / 500) fail(stats.leaks + ' far respellings readable')
  // Where nothing bleeped is near, a typed line is hidden or asked about no more than before the rule (5.0% then and now).
  if (stats.farHit > 0.065 * stats.far) fail(`too much hidden or asked about far from any bleep: ${stats.farHit} of ${stats.far}`)
  if (process.env.EXAMPLES) for (const k of process.env.EXAMPLES.split(';')) console.log(k, JSON.stringify(examples[k]))
}
