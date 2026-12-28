// A retime ("Start here", "End here", a dragged edge) keeps a subtitle's words. A bleeped one that is no longer said while any holder is on
// screen must not stay the holder's alone: a typed subtitle over the word masks it or warns, whatever the holder's text says. Which words a
// new line takes is as before. Nothing is masked or warned about less than before the rule: on the same lines (held-develop.json) and after
// the same edits (held-edits-web.json). Part 1: the reported case and its neighbours. Part 2: seeded random edits of 2-4 hand-made lines
// among generated ones. Pure: no browser.
// Run: node tests/heldwords.cjs [rounds] [seed]
const path = require('path'), fs = require('fs'), ts = require('typescript')
const lib = process.env.SUBS_LIB || path.join(__dirname, '../src/lib')
const load = (f) => { const code = ts.transpileModule(fs.readFileSync(f, 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText; const m = { exports: {} }; new Function('module', 'exports', 'require', code)(m, m.exports, (n) => (n.startsWith('.') && n.endsWith('.ts') ? load(path.join(path.dirname(f), n)) : {})); return m.exports }
const S = load(path.join(lib, 'subtitles.ts'))
const { CutMap } = load(path.join(lib, 'cutmap.ts'))
const measure = !!process.env.MEASURE
const fail = (m) => { console.error('FAIL', m); if (!measure) process.exit(1) }
const eq = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }

// ---------------------------------------------------------------- part 1
const WORDS = [{ text: ' שלום', start: 2.2, end: 2.6 }, { text: ' כהן', start: 4.5, end: 4.9 }]
const DUR = 10
let id = 1
// As the editor's "add a subtitle" (EditorTabs.addHere).
const add = (cues, words, at, b) => {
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
// The typed spelling is masked, or the line asks.
const hidden = (name, cues, i, b, typed = 'קאן', words = WORDS) => { const [m, w] = see(cues, i, b, words); if (m.includes(typed) && !w) fail(`${name}: "${m}" shows with no warning`) }
const bleep = new Set([1])

// The reported case: add at 3.5, type, "End here" at 4.2, add at 4.3, type "קאן". The first line's text: innocent, or showing the word.
const reported = (b, first = 'שלום', words = WORDS) => {
  let cues, a, c
  ;[cues, a] = add([], words, 3.5, b)
  cues = retime(type(cues, a, first), a, false, 4.2)
  ;[cues, c] = add(cues, words, 4.3, b)
  return { cues: type(cues, c, 'קאן'), a, c }
}
for (const first of ['שלום', 'כהן', 'שלום כהן', 'גזר', '']) {
  for (const b of [bleep, new Set()]) {
    const r = reported(b, first)
    hidden(`first line "${first}"${b.size ? '' : ', bleeped after'}: second line`, r.cues, r.c, bleep)
    // Saved and opened again (the words are saved with the lines; nothing new is).
    hidden(`first line "${first}", reopened`, S.migrateCues(JSON.parse(JSON.stringify(r.cues)), WORDS), r.c, bleep)
  }
  const r = reported(bleep, first)
  // Which words a new line takes is as before the rule: this one takes none, so it asks and does not mask.
  eq(`first line "${first}": the second holds no word`, by(r.cues, r.c).wi, [])
  eq(`first line "${first}": the second asks`, see(r.cues, r.c, bleep)[1], true)
}
// The first line is judged as before the rule: its own word stays its own.
{
  const r = reported(bleep)
  eq('the first line stays as it was', see(r.cues, r.a, bleep), ['****', false])
  eq('it keeps its word', by(r.cues, r.a).wi, [1])
}
// The second line first somewhere else, then moved onto the word with "Start here"; the first line moved past the word, deleted, split, joined.
for (const first of ['שלום', 'כהן', 'שלום כהן']) {
  let cues, a, c
  ;[cues, a] = add([], WORDS, 3.5, bleep)
  cues = type(cues, a, first)
  ;[cues, c] = add(cues, WORDS, 6, bleep)
  cues = type(cues, c, 'קאן')
  const short = retime(cues, a, false, 4.2)
  const moved = retime(short, c, true, 4.3)
  hidden(`second line moved by "Start here" (first "${first}")`, moved, c, bleep)
  hidden('first line deleted', moved.filter((x) => x.id !== a), c, bleep)
  // (Joined, where the first text does not say the word itself: a line with the word as said and a respelling beside it was never asked about.)
  if (first === 'שלום') hidden('joined', [S.mergeCues(by(moved, a), by(moved, c))], a, bleep)
  const two = type(moved, a, 'שלום שלום')
  const parts = S.splitCue(by(two, a), 5, WORDS, bleep, S.orphansOf(two, bleep, WORDS))
  if (parts) hidden('after a split', two.flatMap((x) => (x.id === a ? parts : [x])), c, bleep)
  // Undo, redo: the earlier list again gives the same answer.
  hidden('undo and redo', moved, c, bleep)
  // The first line moved past the word (its start dragged to 5.0), then a line where it was.
  ;[cues, a] = add([], WORDS, 3.5, bleep)
  cues = retime(retime(type(cues, a, first), a, false, 6), a, true, 5)
  ;[cues, c] = add(cues, WORDS, 4.3, bleep)
  // (As before the rule: taken unless the moved line's text shows it.)
  eq('words of a line where the moved one was', by(cues, c).wi, first === 'שלום' ? [1] : [])
  hidden('a line where it was', type(cues, c, 'קאן'), c, bleep)
}
// Two bleeped words, and the first line shows one of them.
{
  const words = [{ text: ' דני', start: 4, end: 4.15 }, { text: ' כהן', start: 4.5, end: 4.9 }]
  let cues, a, c
  ;[cues, a] = add([], words, 3.5, new Set([0, 1]))
  cues = retime(type(cues, a, 'דני כהן'), a, false, 4.3)
  ;[cues, c] = add(cues, words, 4.35, new Set([0, 1]))
  hidden('two bleeped words', type(cues, c, 'קאן'), c, new Set([0, 1]), 'קאן', words)
}
// A recognizer's line shortened off a word, then a new line over it: with the text as it was, shortened after, or shortened before.
{
  const words = [['אני', 3, 3.3], ['מכיר', 3.4, 3.8], ['את', 3.9, 4.1], ['כהן', 4.5, 4.9], ['היטב', 5, 5.4]].map(([t, start, end]) => ({ text: ' ' + t, start, end }))
  const b = new Set([3]), line = [{ id: 500, start: 2.9, end: 5.5, text: 'אני מכיר את כהן היטב', wi: [0, 1, 2, 3, 4] }]
  for (const [before, after] of [[null, null], [null, 'אני מכיר את'], ['אני מכיר את', null]]) {
    let cues = before ? type(line, 500, before) : line, c
    ;[cues, c] = add(retime(cues, 500, false, 4.2), words, 4.3, b)
    cues = type(cues, c, 'קאן היטב')
    hidden('recognized line shortened', after ? type(cues, 500, after) : cues, c, b, 'קאן', words)
  }
}
// An unbleeped word with the same text, nearby or far; a cut word the first line's text reads like.
for (const at of [2.2, 12]) {
  const words = [{ text: ' כהן', start: at, end: at + 0.4 }, { text: ' כהן', start: 4.5, end: 4.9 }].sort((x, y) => x.start - y.start)
  const k = words.findIndex((w) => w.start === 4.5), b = new Set([k])
  const r = reported(b, 'כהן', words)
  hidden('namesake: second line', r.cues, r.c, b, 'קאן', words)
  eq('namesake: the first line stays masked', see(r.cues, r.a, b, words)[0], '****')
}
// The original holder deleted after other lines were added over the word: the line that was asked about then is still asked about.
{
  let cues, a, h, c
  ;[cues, a] = add([], WORDS, 1, bleep)
  ;[cues, h] = add(cues, WORDS, 3.5, bleep)
  cues = retime(type(type(cues, a, 'קאן'), h, 'כהן'), h, false, 4.45)
  ;[cues, c] = add(cues, WORDS, 4.65, bleep)
  cues = type(cues, c, 'גזר')
  eq('the holder deleted: the first line asks', see(cues.filter((x) => x.id !== h), a, bleep)[1], true)
}
// The editor keeps each line's warning while this key stays ([Editor.maskWarned]): shortening another line must change it.
{
  const r = reported(bleep), long = retime(r.cues, r.c, true, 6.5), back = retime(long, r.a, false, 5.5)
  if (S.orphansKey(S.orphansOf(back, bleep, WORDS)) === S.orphansKey(S.orphansOf(retime(back, r.a, false, 4.2), bleep, WORDS))) fail('the warnings cache key does not see a word left off screen')
}
console.log('heldwords: cases ok')

// The shared cases (shared/vectors/subs/held.json, run by the app's HeldWordsTest too).
{
  const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/held.json'), 'utf8'))
  for (const c of vec.cases) {
    const words = c.words.map((w) => ({ ...w })), b = new Set(c.bleeped), cues = c.lines.map((l, i) => ({ id: i + 1, ...l }))
    if (c.cut) S.setWordCuts(words, new CutMap(c.cut))
    const o = S.orphansOf(cues, b, words)
    eq('vector ' + c.name, cues.map((x) => [S.maskCue(x, words, b, o), S.maskWarning(x, words, b, o)]), c.want)
    // (The line added is not among [lines] yet where they already hold it.)
    if (c.added) eq('vector words of a new line: ' + c.name, S.handWords(cues.filter((x) => x.start !== c.added.start), words, c.added.start, c.added.end), c.added.wi)
  }
  console.log('heldwords: ' + vec.cases.length + ' shared vectors ok')
}

// Old against new on the same states (shared/vectors/subs/held-develop.json): nothing masked or asked about before shows now.
{
  const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/held-develop.json'), 'utf8'))
  let tokens = 0
  for (const [n, c] of vec.cases.entries()) {
    const words = c.words.map(([text, start, end]) => ({ text: ' ' + text, start, end })), b = new Set(c.bleeped)
    const cues = c.lines.map(([start, end, text, wi], i) => ({ id: i + 1, start, end, text, wi }))
    if (c.cut) S.setWordCuts(words, new CutMap(c.cut))
    const o = S.orphansOf(cues, b, words)
    cues.forEach((x, i) => {
      const [was, warned] = c.develop[i], m = S.maskCue(x, words, b, o).split(/\s+/), warn = S.maskWarning(x, words, b, o)
      was.split(/\s+/).forEach((t, p) => {
        if (!warned && !t.includes('****')) return
        tokens++
        if (!warn && !(m[p] ?? '').includes('****')) fail(`develop's case ${n}, line ${i}: "${x.text}" showed "${was}"${warned ? ' and asked' : ''}, now "${m.join(' ')}" with no warning`)
      })
    })
  }
  console.log('heldwords: ' + vec.cases.length + " of develop's states ok (" + tokens + ' tokens hidden or asked about)')
}

// The same edits through develop's rules and these (shared/vectors/subs/held-edits-web.json: edit sequences made with develop's rules, and
// what they gave after each edit): no word develop hid or asked about shows now with no warning.
{
  const { replay } = require('./editops.cjs')
  const vec = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/held-edits-web.json'), 'utf8'))
  const lost = []
  let states = 0, diverged = 0
  for (const q of vec.sequences) { const r = replay(S, CutMap, q, lost); states += r.states; if (r.diverged) diverged++ }
  if (lost.length) { lost.sort((a, b) => a.ops.length - b.ops.length); fail(`${lost.length} words develop hid or asked about show after the same edits; the shortest: ${JSON.stringify(lost[0])}`) }
  if (states < 3000 || diverged > vec.sequences.length / 20) fail(`the sequences no longer line up with develop's: ${states} line states, ${diverged} ended early`)
  console.log(`heldwords: ${vec.sequences.length} of develop's edit sequences ok (${states} line states, ${diverged} ended early)`)
}

// ---------------------------------------------------------------- lines that overlap
// An imported file (and a project of the app, before an edge stopped at the neighbour) can hold overlapping lines, and only the first one in
// the list that has the time is drawn (cueAt). Random edits with free edges: at every moment a bleeped word is said while no subtitle holding
// it is drawn and one holding it lies under the drawn one (or none is drawn for the whole word), the drawn line hides it and its forms or asks.
{
  const vocab = [['כהן', 'כהנ', 'וכהן'], ['דני', 'דאני', 'לדני'], ['תפוז', 'תפוס', 'טפוז'], ['שלום'], ['מחר'], ['גזר']]
  let judged = 0
  const leaks = []
  for (let round = 0; round < 1500; round++) {
    let x = 911 + round
    const rnd = () => { x = (x + 0x6D2B79F5) >>> 0; let t = Math.imul(x ^ (x >>> 15), 1 | x); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
    const pick = (a) => a[Math.floor(rnd() * a.length)], r3 = (v) => +v.toFixed(3)
    let t = 0.4
    const words = Array.from({ length: 4 + Math.floor(rnd() * 6) }, () => { t += 0.05 + (rnd() < 0.3 ? 0.5 + rnd() * 0.9 : rnd() * 0.3); const a = r3(t); t += 0.15 + rnd() * 0.35; return { text: pick(pick(vocab)), start: a, end: r3(t) } })
    let cues = S.wordsToCues(words, 1 + Math.floor(rnd() * 3)), b = new Set([...words.keys()].filter(() => rnd() < 0.25))
    const log = []
    for (let step = 0; step < 10 && cues.length; step++) {
      const c = pick(cues), r = rnd()
      if (r < 0.45) {
        const start = rnd() < 0.5, at = r3((start ? c.start : c.end) + rnd() * 3 - 1.5)
        cues = cues.map((y) => (y === c ? S.retimeCue(y, start, at, 0, DUR * 10) : y)); log.push(['edge', c.id, start, at])
      } else if (r < 0.7) {
        const text = rnd() < 0.5 ? pick(words).text : pick(pick(vocab))
        cues = cues.map((y) => (y === c ? { ...y, text } : y)); log.push(['type', c.id, text])
      } else if (r < 0.77) {
        const n = cues[cues.indexOf(c) + 1]
        if (n) { cues = cues.filter((y) => y !== n).map((y) => (y === c ? S.mergeCues(c, n) : y)); log.push(['join', c.id]) }
      } else if (r < 0.84) {
        const parts = S.splitCueAtTime(c, (c.start + c.end) / 2, words, b, S.orphansOf(cues, b, words))
        if (parts) { cues = cues.flatMap((y) => (y === c ? parts : [y])); log.push(['split', c.id]) }
      } else if (r < 0.92) {
        cues = cues.filter((y) => y !== c); log.push(['delete', c.id])
      } else {
        const k = Math.floor(rnd() * words.length)
        b = new Set(b); if (b.has(k)) b.delete(k); else b.add(k); log.push(['bleep', k])
      }
      const o = S.orphansOf(cues, b, words)
      for (const k of b) {
        const w = words[k], at = []
        for (let q = w.start; q < Math.max(w.end, w.start + 0.08) - 0.0105; q += 0.01) at.push(q)
        const holders = cues.filter((y) => y.wi.includes(k))
        const never = holders.some((y) => Math.min(y.end, Math.max(w.end, w.start + 0.08)) - Math.max(y.start, w.start) >= 0.01) && !at.some((q) => holders.includes(S.cueAt(cues, q)))
        for (const q of at) {
          const d = S.cueAt(cues, q)
          if (!d || holders.includes(d) || d.end - q < 0.01 || (!never && !holders.some((y) => q >= y.start && q + 0.01 <= y.end))) continue
          judged++
          // (The word itself, and the word it is a form of or its forms: two forms of one word can be further apart than the rules go.)
          const group = vocab.find((v) => v.includes(w.text)), forms = w.text === group[0] ? group : [w.text, group[0]]
          const shown = S.maskCue(d, words, b, o)
          // (Another form that the drawn line says itself, unbleeped, is that word and not this one.)
          const own = (f) => f !== w.text && d.wi.some((j) => !b.has(j) && words[j].text === f)
          if (!S.maskWarning(d, words, b, o) && shown.split(' ').some((f) => forms.includes(f) && !own(f))) leaks.push({ round, shown, q: r3(q), word: w, cues: cues.map((y) => [y.start, y.end, y.text, y.wi]), log })
        }
      }
    }
  }
  console.log('heldwords overlapping lines, random edits:', JSON.stringify({ judged, readable: leaks.length }))
  if (judged < 3000) fail('the run no longer reaches lines drawn over a holder: ' + judged)
  if (leaks.length) fail('a bleeped word is readable over a hidden line: ' + JSON.stringify(leaks.sort((a, b) => a.log.length - b.log.length)[0]))
}

// ---------------------------------------------------------------- part 2
// [onto]: also "moved onto a word": a hand-made line brought onto a bleeped word after the word began, or to end inside it, once its holder
// was taken off it. Such a run makes far more respellings that the rules have never seen (in a line that holds the word, or beside one that
// is on screen for it), so only the run without it bounds those and what is hidden far from any bleep.
// [spokenForms]: prefixed forms and respellings are among the spoken words too, so a line's own word can be a form of a bleeped one. Such a
// run shows the limits in docs/followups.md that only typed text reaches otherwise, so it bounds only what this rule promises there.
function random(onto, rounds, seed, spokenForms = false) {
  const rnd = () => { seed = (seed + 0x6D2B79F5) >>> 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
  // Made-up lines. [word, respellings]: the first respellings are near the word, the last one far (only the word's place gives it away).
  const VOCAB = [['כהן', ['כהנ', 'וכהן', 'קאן']], ['דני', ['דאני', 'דניי', 'תאני']], ['תפוז', ['תפוס', 'טפוז', 'דבוס']], ['שלום', []], ['מחר', []], ['בית', []], ['ענן', []], ['לא', []], ['כן', []]]
  const OTHER = ['חתול', 'גזר', 'מנורה', 'אופק']
  const during = (c, w) => Math.min(Math.max(w.end, w.start + 0.08), c.end) - Math.max(w.start, c.start) >= 0.00999
  // Whether a line still sits around its own words: it starts before its first word ends and reaches at most 1 s (CUE_TAIL_MAX_MS) past
  // them, earlier or later.
  const around = (c, words) => {
    const own = c.wi.map((k) => words[k]), ends = own.map((w) => Math.max(w.end, w.start + 0.08))
    return c.start >= Math.min(...own.map((w) => w.start)) - 1.0001 && c.start <= Math.min(...ends) && c.end <= Math.max(...ends) + 1.0001
  }
  const stats = { steps: 0, typed: 0, judged: 0, leaks: 0, leakKinds: {}, far: 0, farHit: 0 }
  // (The word and its forms; the last of a group is the far one.)
  const group = (w) => { const v = VOCAB.find((x) => x[0] === w || x[1].includes(w)); return [v[0], ...v[1]] }
  // Lines that show a form of a bleeped word no line on screen holds, with nothing masked and no warning, though they are typed or retimed
  // off their own words.
  let nobodys = 0
  const offForm = []
  const examples = {}
  for (let round = 0; round < rounds; round++) {
    const r0 = seed
    const words = []
    let t = 0.4
    const n = 6 + Math.floor(rnd() * 8)
    for (let k = 0; k < n; k++) { t += 0.05 + (rnd() < 0.3 ? 0.6 + rnd() * 1.5 : rnd() * 0.3); const len = 0.2 + rnd() * 0.3; // (With forms: mostly the words that have them.)
      let said = VOCAB[Math.floor(rnd() * (spokenForms ? 4 : VOCAB.length))][0]
      if (spokenForms && group(said).length > 1 && rnd() < 0.5) { const g = group(said); said = g[Math.floor(rnd() * g.length)] }
      words.push({ text: ' ' + said, start: +t.toFixed(3), end: +(t + len).toFixed(3) }); t += len }
    const dur = t + 3
    let b = new Set()
    for (let k = 0; k < n; k++) if (rnd() < (spokenForms ? 0.25 : 0.15)) b.add(k)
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
        // Every line on screen during any real part of the word: 10 ms of it or more (CUE_SAID_MIN_MS), from its start to its end.
        const said = [...b].filter((k) => during(c, words[k]))
        // Nothing bleeped is near: how often anything is hidden or asked about.
        if (hand.has(c.id) && c.text && !near) { stats.far++; if (warn || m !== c.text) stats.farHit++ }
        if (warn) continue
        const shown = new Set(m.split(/\s+/))
        for (const k of said) {
          stats.judged++
          const w = words[k].text.trim()
          const forms = [w, ...group(w).filter((f) => f !== w)]
          // The word typed, or a respelling of it, is readable in a line on screen while it is said (unless it is, as typed, an unbleeped
          // word that is said while the line is on screen, or one that the line holds). A line retimed off the words it holds does not get
          // away with showing one of them over a bleeped word that no line on screen holds (held off screen, or by none and begun before it).
          const holders = cues.filter((x) => x.wi.includes(k))
          const nobody = !c.wi.includes(k) && (holders.length ? !holders.some((x) => during(x, words[k])) : words[k].start < c.start - 0.01)
          const kept = !nobody || (c.wi.length && around(c, words))
          if (nobody) nobodys++
          const bad = forms.filter((f) => shown.has(f) && !words.some((x, j) => !b.has(j) && x.text.trim() === f && (c.wi.includes(j) ? kept : x.start < c.end && x.end > c.start)))
          if (!bad.length) continue
          const typedAs = c.text.split(/\s+/), asSaid = c.wi.length && typedAs.length === c.wi.length && c.wi.every((i, p) => words[i].text.trim() === typedAs[p])
          if (nobody && !m.includes('****') && !(asSaid && around(c, words))) offForm.push({ round, f: bad[0], w, line: [c.start, c.end, c.text, c.wi], log: log.slice() })
          const f = bad[0]
          const kind = (f === w ? 'exact' : forms.indexOf(f) === forms.length - 1 ? 'far respelling' : 'near respelling') + (c.wi.includes(k) ? ', holds the word' : cues.some((x) => x.id !== c.id && x.wi.includes(k) && during(x, words[k])) ? ', another line on screen holds it' : cues.some((x) => x.id !== c.id && x.wi.includes(k)) ? ', another line off screen holds it' : ', no line holds it') + (c.wi.length ? '' : ', line without words') + (c.start > words[k].start ? ', began during the word' : '')
          stats.leaks++
          stats.leakKinds[kind] = (stats.leakKinds[kind] || 0) + 1
          if (!examples[kind] || log.length < examples[kind].log.length) examples[kind] = { round, f, w, k, line: { start: c.start, end: c.end, text: c.text, wi: c.wi }, words: words.map((x, j) => [x.text.trim(), x.start, x.end, b.has(j)]), cues: cues.map((x) => [x.id, x.start, x.end, x.text, x.wi]), log: log.slice() }
        }
      }
    }
    for (let step = 0; step < 16; step++) {
      // (All draws up front, so that a run with another version of the rules takes the same edits.)
      const r = rnd(), p1 = rnd(), p2 = rnd(), p3 = rnd(), p4 = rnd(), p5 = onto ? rnd() : 1, p6 = onto ? rnd() : 1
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
        else if (w && p3 < 0.75) { const f = group(w.text.trim()).filter((x) => x !== w.text.trim()); if (f.length) tk = f[Math.floor(p4 * f.length)] }
        // (With forms, often the line's own words as said.)
        const text = spokenForms && h.wi.length && p2 < 0.6 ? h.wi.map((k) => words[k].text.trim()).join(' ') : h.text && p4 < 0.3 ? h.text + ' ' + tk : tk
        save(); cues = cues.map((x) => (x.id === h.id ? { ...x, text } : x)); stats.typed++; log.push(['type', h.id, text])
      } else if (r < 0.65) {
        // Retime: "Start here", "End here" or a dragged edge, mostly of a hand-made line.
        // (With forms, often a generated line: it shows its own words as said.)
        const x = p4 < (spokenForms ? 0.4 : 0.8) ? h : c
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
      } else if (onto && r < 0.97) {
        // A hand-made line moved onto a bleeped word after the word began ("Start here" inside it), or to end inside it, its holder first
        // taken off the word: the same buttons, in the order that leaves the word to no line on screen.
        const near = [...b], k = near[Math.floor(p6 * near.length)]
        if (k === undefined || !h) continue
        const w = words[k], start = p5 < 0.7, inside = +(w.start + 0.012 + p3 * Math.max(0, w.end - w.start - 0.024)).toFixed(3)
        let next = cues
        const move = (x, st, at) => { const c = next.find((y) => y.id === x); next = next.map((y) => (y.id === x ? S.retimeCue(c, st, at, ...S.cueRoom(next, c, dur)) : y)) }
        for (const x of cues) if (x.id !== h.id && x.wi.includes(k)) { if (start) move(x.id, false, +(w.start - 0.05 - p2 * 0.3).toFixed(3)); else move(x.id, true, +(w.end + 0.05 + p2 * 0.3).toFixed(3)) }
        move(h.id, start, inside)
        save(); cues = next; log.push(['move onto', h.id, k, start, inside])
      } else {
        const s = stack.pop()
        if (!s) continue
        cues = s[0]; b = s[1]; log.push(['undo'])
      }
      check()
    }
  }
  const label = 'heldwords random' + (onto ? ', moved onto a word' : '') + (spokenForms ? ', forms among the spoken words' : '') + ':'
  if (spokenForms) {
    console.log(label, JSON.stringify({ steps: stats.steps, judged: stats.judged, offScreen: nobodys, readable: offForm.length }))
    if (nobodys < rounds / 20) fail('the run no longer reaches lines over a word held off screen: ' + nobodys)
    if (offForm.length) fail('a form of a word held off screen is readable with no warning: ' + JSON.stringify(offForm.sort((a, b) => a.log.length - b.log.length)[0]))
    return
  }
  console.log(label, JSON.stringify(stats))
  // The one thing left is a respelling two letters off a short word ("תאני" for "דני"): where the line does not hold the word by its place, the
  // rule for respellings has never seen it (before this test's rule too). Everything else must be hidden or asked about.
  const bad = Object.keys(stats.leakKinds).filter((k) => !k.startsWith('far respelling') || k.includes('off screen') || (k.includes('no line holds it') && k.includes('began during')))
  if (bad.length) fail('readable with no warning: ' + bad.join('; ') + ' ' + JSON.stringify(examples[bad[0]]))
  if (!onto && stats.leaks > rounds / 500) fail(stats.leaks + ' far respellings readable')
  // Where nothing bleeped is near, a typed line is hidden or asked about no more than before the rule (5.0% then and now).
  if (!onto && stats.farHit > 0.065 * stats.far) fail(`too much hidden or asked about far from any bleep: ${stats.farHit} of ${stats.far}`)
  if (process.env.EXAMPLES) for (const k of process.env.EXAMPLES.split(';')) console.log(k, JSON.stringify(examples[k]))
}
random(false, Number(process.argv[2] || 3000), Number(process.argv[3] || 20261228) >>> 0)
random(true, Number(process.argv[2] || 3000), Number(process.argv[3] || 29) >>> 0)
random(false, Number(process.argv[2] || 3000), Number(process.argv[3] || 7) >>> 0, true)
random(true, Number(process.argv[2] || 3000), Number(process.argv[3] || 11) >>> 0, true)
