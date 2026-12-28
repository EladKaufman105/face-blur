// Seeded random edit sequences (add, type, "Start here"/"End here", split, join, delete, undo, bleep, cut) to run through the subtitle rules of
// two versions: what one version hid or asked about, the other must too, after the same edits. Used by heldwords.cjs, with the results of
// develop's rules (before subtitles retimed off a word were handled) stored in shared/vectors/subs/held-edits-web.json.
const VOCAB = [['כהן', ['כהנ', 'וכהן', 'קאן']], ['דני', ['דאני', 'דניי', 'תאני']], ['תפוז', ['תפוס', 'טפוז', 'דבוס']], ['שלום', []], ['מחר', []], ['כן', []]]
const OTHER = ['חתול', 'גזר', 'אופק']

const rng = (seed) => () => { seed = (seed + 0x6D2B79F5) >>> 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
const sorted = (cues) => [...cues].sort((a, b) => a.start - b.start)

/** One sequence's editor, over [S] (lib/subtitles.ts) and [CutMap]. */
function editor(S, CutMap, start) {
  let words = start.words.map(([text, a, b]) => ({ text: ' ' + text, start: a, end: b }))
  let id = 1000
  const dur = words[words.length - 1].end + 3
  let cues = S.wordsToCues(words, start.perLine).map((c, i) => ({ ...c, id: i + 1 }))
  cues = cues.filter((c, i) => !start.gone.includes(i))
  let bleeped = new Set(start.bleeped), cuts = []
  const stack = []
  const orphans = () => S.orphansOf(cues, bleeped, words)
  const setCuts = () => { words = words.map((w) => ({ ...w })); if (cuts.length) S.setWordCuts(words, new CutMap(cuts)) }
  return {
    dur,
    get cues() { return sorted(cues) },
    get words() { return words },
    /** [op]: a name, then the line (its place in time order), then the times or text. */
    apply(op) {
      const [name, i, x] = op
      const c = sorted(cues)[i]
      const save = () => stack.push([cues, bleeped, cuts])
      if (name === 'add') {
        const at = i
        if (cues.some((y) => at >= y.start && at < y.end)) return
        const next = sorted(cues).find((y) => y.start > at), end = Math.min(at + 2, next ? next.start : at + 2)
        if (end - at < 0.3) return
        save(); cues = [...cues, { id: id++, start: at, end, text: '', wi: S.handWords(cues, words, at, end, S.withCovered(words, bleeped)) }]
      } else if (name === 'undo') {
        const s = stack.pop()
        if (s) { [cues, bleeped, cuts] = s; setCuts() }
      } else if (name === 'bleep') {
        save(); bleeped = new Set(bleeped); if (bleeped.has(i)) bleeped.delete(i); else bleeped.add(i)
      } else if (name === 'cut') {
        save(); cuts = [...cuts, [words[i].start, words[i].end]]; setCuts()
      } else if (!c) {
        return
      } else if (name === 'type') {
        save(); cues = cues.map((y) => (y === c ? { ...y, text: x } : y))
      } else if (name === 'start' || name === 'end') {
        const [lo, hi] = S.cueRoom(cues, c, dur)
        save(); cues = cues.map((y) => (y === c ? S.retimeCue(y, name === 'start', x, lo, hi) : y))
      } else if (name === 'split') {
        const parts = S.splitCueAtTime(c, x, words, bleeped, orphans())
        if (!parts) return
        save(); parts[1] = { ...parts[1], id: id++ }; cues = cues.flatMap((y) => (y === c ? parts : [y]))
      } else if (name === 'join') {
        const n = sorted(cues)[i + 1]
        if (!n) return
        save(); cues = cues.filter((y) => y !== n).map((y) => (y === c ? S.mergeCues(c, n) : y))
      } else if (name === 'del') {
        save(); cues = cues.filter((y) => y !== c)
      }
    },
    /** Per line: its text, the text shown, and whether it asks. */
    results() {
      const o = orphans()
      return sorted(cues).map((c) => [c.text, S.maskCue(c, words, bleeped, o), S.maskWarning(c, words, bleeped, o) ? 1 : 0])
    },
  }
}

/** The start and [steps] edits of sequence [n] of [seed] ([spoken]: see [said]), made against [S]'s editor (returned with what it gave after each). */
function sequence(S, CutMap, seed, n, steps = 14, spoken = false) {
  const rnd = rng((seed * 1000003 + n) >>> 0), pick = (a) => a[Math.floor(rnd() * a.length)]
  const count = 3 + Math.floor(rnd() * 6)
  const words = []
  // [spoken]: prefixed forms and respellings are said too, not only typed.
  const said = () => { const [base, forms] = pick(VOCAB); return spoken && forms.length && rnd() < 0.5 ? pick(forms) : base }
  let t = 0.4
  for (let k = 0; k < count; k++) { t += 0.05 + (rnd() < 0.3 ? 0.5 + rnd() * 1.2 : rnd() * 0.3); const len = 0.12 + rnd() * 0.4; words.push([said(), +t.toFixed(3), +(t + len).toFixed(3)]); t += len }
  const bleeped = [...words.keys()].filter(() => rnd() < 0.2)
  if (!bleeped.length) bleeped.push(Math.floor(rnd() * count))
  const perLine = 1 + Math.floor(rnd() * 3)
  const start = { words, bleeped, perLine, gone: [...Array(count).keys()].filter(() => rnd() < 0.5) }
  const ed = editor(S, CutMap, start)
  const ops = [], got = []
  const r3 = (x) => +Math.max(0, x).toFixed(3)
  for (let s = 0; s < steps; s++) {
    const cues = ed.cues, i = Math.floor(rnd() * cues.length), c = cues[i], r = rnd()
    // (A bleeped word, and a time in it or around it.)
    const w = ed.words[pick(bleeped)], around = w.start - 0.5 + rnd() * (w.end - w.start + 1)
    let op
    if (r < 0.22 || !c) op = ['add', r3(rnd() < 0.7 ? w.start - 1.2 + rnd() * 1.8 : rnd() * (ed.dur - 1))]
    else if (r < 0.46) {
      const near = ed.words.filter((x) => x.start < c.end + 0.8 && x.end > c.start - 0.8)
      const one = () => { const x = near.length && rnd() < 0.8 ? pick(near).text.trim() : pick(OTHER); const group = VOCAB.find((v) => v[0] === x || v[1].includes(x)), forms = group ? [group[0], ...group[1]].filter((f) => f !== x) : []; return forms.length && rnd() < 0.45 ? pick(forms) : x }
      op = ['type', i, rnd() < 0.3 ? one() + ' ' + one() : rnd() < 0.2 && c.text ? c.text + ' ' + one() : one()]
    } else if (r < 0.72) { const st = rnd() < 0.4; op = [st ? 'start' : 'end', i, r3(rnd() < 0.7 ? around : (st ? c.start : c.end) + (rnd() - 0.5) * 3)] }
    else if (r < 0.78) op = ['split', i, r3(c.start + rnd() * (c.end - c.start))]
    else if (r < 0.83) op = ['join', i]
    else if (r < 0.87) op = ['del', i]
    else if (r < 0.92) op = ['undo']
    else if (r < 0.97) op = ['bleep', Math.floor(rnd() * count)]
    else op = ['cut', Math.floor(rnd() * count)]
    ed.apply(op)
    ops.push(op)
    got.push(ed.results())
  }
  return { start, ops, got }
}

/**
 * [seq] (made against the other version) through [S]: [lost] gets every word that version hid or asked about and that now shows with no
 * warning. A sequence ends early where the two versions' lines no longer say the same (a split one refused and the other did not).
 */
function replay(S, CutMap, seq, lost) {
  const ed = editor(S, CutMap, seq.start)
  let states = 0
  for (let s = 0; s < seq.ops.length; s++) {
    ed.apply(seq.ops[s])
    const flat = (lines) => lines.flatMap(([text, shown, warn]) => { const m = shown.split(/\s+/); return text.split(/\s+/).filter(Boolean).map((t, p) => [t, (m[p] ?? '').includes('****'), warn]) })
    const was = seq.got[s], now = ed.results(), a = flat(was), b = flat(now)
    const lines = (l) => JSON.stringify(l.map((x) => x[0]))
    states += now.length
    if (a.length !== b.length || a.some((x, p) => x[0] !== b[p][0])) return { states, diverged: true }
    a.forEach(([t, hid, warned], p) => {
      if ((hid || warned) && !b[p][1] && !b[p][2]) lost.push({ step: s, token: t, was, now, start: seq.start, ops: seq.ops.slice(0, s + 1) })
    })
    // (The same words in other lines: a split went one way only, and the edits after it would reach other lines.)
    if (lines(was) !== lines(now)) return { states, diverged: true }
  }
  return { states, diverged: false }
}

module.exports = { editor, sequence, replay }
