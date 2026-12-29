// Subtitles appear a little before the speech starts and leave a little before it ends (cueTimes, the app's CueHold), and a bleep never reads
// a cue's start or end: the words keep their times, and the bleep spans are made from them. The vectors (shared/vectors/subs/cues.json) are
// the ones the app's CueHoldTest runs. Pure: no browser. Run: node tests/cuehold.cjs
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
const { speechOnset, speechEnd, cueAppears, cueLeaves, wordsToCues, bleepSpan, maskCue, maskWarning, orphansOf, handWords } = lib('subtitles.ts')
const { quietBelow } = lib('silence.ts')
const { holdTimes, holdTimesUpTo } = lib('holdframes.ts')
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const near = (name, got, want) => { if (!(Math.abs(got - want) < 1e-9)) fail(`${name}: ${got} (wanted ${want})`) }
const same = (name, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) fail(`${name}: ${JSON.stringify(got)} (wanted ${JSON.stringify(want)})`) }
const W = (list) => list.map(([text, start, end]) => ({ text: ' ' + text, start, end }))
/** The 20 ms dB envelope of a sound that speaks in the [from, to) ms stretches and is quiet elsewhere. */
const env = (totalMs, speech, thr) => {
  const db = Float32Array.from({ length: Math.floor(totalMs / 20) }, (_, i) => speech.some(([a, b]) => i * 20 >= a && i * 20 < b) ? -20 : -60)
  return { db, thr: thr ?? quietBelow(db) }
}
const ms = (s) => Math.round(s * 1000)
const times = (cues) => cues.map((c) => [ms(c.start), ms(c.end)])

// ---- leaving and appearing
near('close next cue is waited for', cueLeaves(2000, 3000, 3100), 3100)
near('0.25 s is still close', cueLeaves(2000, 3000, 3210), 3210)
near('a longer pause', cueLeaves(2000, 3000, 3211), 2960)
near('far next cue', cueLeaves(2000, 3000, 9000), 2960)
near('the last cue', cueLeaves(2000, 3000, undefined), 2960)
near('a short cue stays 0.8 s', cueLeaves(2000, 2100, undefined), 2800)
near('a short cue is not held over the next', cueLeaves(2000, 2100, 2500), 2500)
near('overlapping words end before the next starts', cueLeaves(2000, 3200, 3000), 3000)
near('the cap is last', cueLeaves(2000, 2050, 2100), 2100)
near('the cap is last, tiny cue', cueLeaves(2000, 2050, 2010), 2010)
near('just before the speech', cueAppears(1000), 900)
near('never before 0', cueAppears(40), 0)
near('after the one before', cueAppears(1000, 950, 300), 1050)
near('words 30 ms apart', cueAppears(1000, 950, 30), 990)
near('words at the same start', cueAppears(1000, 950, 0), 990)

// ---- a frozen stretch (one long frame) is drawn again when a subtitle on it changes (the same cases as the app's HoldFramesTest)
{
  const cue = [{ start: 1.2, end: 1.6 }]
  same('an ordinary frame', holdTimes(1.19, 0.04, cue, false), [1.19])
  same('no subtitle in it', holdTimes(3, 2, cue, false), [3])
  same('the changes', holdTimes(1, 1, cue, false), [1, 1.2, 1.6])
  same('on all along', holdTimes(1.3, 0.2, cue, false), [1.3])
  if (holdTimes(1.3, 0.2, cue, true).length < 6) fail('a moving effect moves')
  if (holdTimes(0, 3600, cue, true).length > 20) fail('an hour of one picture')
  // A line appears inside a cut and is still on after it: it shows where the cut ends.
  same('a change inside a cut', holdTimes(10, 20, [{ start: 10, end: 13.9 }, { start: 13.9, end: 16 }], false, 1 / 30, [[12, 14]]), [10, 13.9, 14, 16])
  const long = [{ start: 0, end: 60 }, { start: 60, end: 100 }]
  const few = holdTimesUpTo(30, 0, 100, long, true)
  if (few.length > 30 || !few.includes(60)) fail('at most so many in memory, the change among them: ' + few.length)
}

// ---- a sentence cut for its length leaves no word alone (the same cases as the app's SubLanguagesTest)
{
  const texts = (s) => wordsToCues(W(s.split(' ').map((x, i) => [x, i * 0.3, i * 0.3 + 0.25]))).map((c) => c.text)
  same('up to the comma', texts('זה המפל הנסתר שחברים שלכם לא מספרים לכם עליו וואו, וואו איזה יופי'), ['זה המפל הנסתר שחברים שלכם לא מספרים לכם עליו וואו,', 'וואו איזה יופי'])
  same('one word along', texts('עונת השיטפונה וגם פה בבסיסי צה"ל יש נופים מרהיבים, ריחות ניחוחיים,'), ['עונת השיטפונה וגם פה בבסיסי צה"ל יש נופים מרהיבים,', 'ריחות ניחוחיים,'])
  same('a one-word sentence stays', texts('שלום לכולם. וואו! יפה מאוד'), ['שלום לכולם.', 'וואו!', 'יפה מאוד'])
}

// ---- where the speech starts and ends
{
  near('a word that starts late', speechOnset(env(8000, [[0, 2901], [3500, 4501]]), 4000, 4500, 2900), 3500)
  const e = env(8000, [[500, 1501], [3000, 4501]])
  near('a word given in silence', speechOnset(e, 2100, 3900, 1500), 3000)
  near('never past the word', speechOnset(e, 2100, 2500, 1500), 2050)
  const loud = env(8000, [[0, 8000]])
  near('no pause: not pulled to the bound', speechOnset(loud, 4000, 4500, 0), 3950)
  near('no sound', speechOnset(undefined, 4000, 4500, 0), 3950)
  near('a stop consonant is not a pause', speechOnset(env(8000, [[3500, 3800], [3840, 4501]], -40), 4000, 4500, 0), 3500)
  near('three quiet steps are', speechOnset(env(8000, [[3500, 3780], [3840, 4501]], -40), 4000, 4500, 0), 3840)
  const d = env(8000, [[0, 1400], [1420, 1700], [3000, 6001]])
  near('the end goes on to the pause', speechEnd(d, 600, 1000), 1700)
  near('the end comes back to the speech', speechEnd(d, 600, 2200, 3000), 1700)
  near('speech up to the next', speechEnd(loud, 600, 1000, 1300), 1340)
  near('no pause and nothing next', speechEnd(loud, 4000, 5000), 5000)
  near('no sound: end', speechEnd(undefined, 600, 1000), 1100)
}

// ---- the shared vectors, the same as the app's
{
  const { cases } = JSON.parse(fs.readFileSync(path.join(__dirname, '../../shared/vectors/subs/cues.json'), 'utf8'))
  if (cases.length < 18) fail('vectors missing: ' + cases.length)
  for (const c of cases) {
    const words = W(c.words.map(([a, b, t]) => [t, a / 1000, b / 1000]))
    const e = c.noEnvelope ? undefined : env(c.totalMs, c.speech)
    same(c.name, times(wordsToCues(words, c.maxWords ?? 0, 0, (c.duration ?? 0) / 1000, e)), c.cues)
  }
}

// ---- cues made from words
const speech = [[0, 2900], [3500, 6000], [19900, 21700], [22300, 25000]]
{
  const ws = W([['a', 0, 0.5], ['b', 0.6, 1.2], ['c', 1.3, 2.9], ['d', 4, 4.5], ['e', 4.6, 5.2], ['f.', 5.3, 6], ['g', 20, 21], ['h', 22.5, 23]])
  const before = JSON.stringify(ws)
  const cues = wordsToCues(ws, 0, 0, 0, env(25000, speech))
  if (cues.length !== 4) fail('cues: ' + cues.length)
  same('starts', times(cues).slice(1).map((t) => t[0]), [3400, 19800, 22200])
  same('ends', times(cues).slice(0, 3).map((t) => t[1]), [2860, 5960, 21660])
  for (let i = 0; i < cues.length - 1; i++) if (cues[i].end > cues[i + 1].start) fail('overlap at ' + i)
  same('the words keep their times', JSON.parse(JSON.stringify(ws)), JSON.parse(before))
  near('the last cue never outlasts the sound', wordsToCues(W([['a', 0, 1.9]]), 0, 0, 1.5).pop().end, 1.5)
  near('and leaves just before the word ends', wordsToCues(W([['a', 0, 1.9]]), 0, 0, 2).pop().end, 1.96)
}
// words per subtitle: no overlap and no empty cue, 100 ms words too, with and without the sound
{
  const short = W([['a', 0, 0.1], ['b', 0.1, 0.2], ['c', 0.2, 0.3], ['d', 0.3, 0.4]])
  for (const e of [undefined, env(800, [[0, 800]])]) {
    const sc = wordsToCues(short, 1, 0, 0, e)
    for (let i = 0; i < sc.length - 1; i++) if (sc[i].end > sc[i + 1].start + 1e-9 || sc[i].end <= sc[i].start) fail('short words: ' + JSON.stringify(times(sc)))
  }
}

// the cues as they were made before (from the first word to the last, at least 0.8 s, never over the next)
const oldCues = (cues, ws) => cues.map((c, i) => {
  const start = Math.min(...c.wi.map((k) => ws[k].start))
  const last = Math.max(...c.wi.map((k) => ws[k].end))
  const next = cues[i + 1] ? Math.min(...cues[i + 1].wi.map((k) => ws[k].start)) : Infinity
  return { ...c, start, end: Math.max(Math.min(Math.max(last, start + 0.8), next), start + 0.2) }
})

// ---- privacy: the same bleeped words give the same masked texts and warnings with these times as with the old cue times
{
  const ws = W([['שלום', 0, 0.5], ['דני', 0.6, 1.2], ['אמר.', 1.3, 2.9], ['לשרון', 4, 4.5], ['ולרון', 4.6, 5.2], ['בבית.', 5.3, 6], ['תודה', 20, 21], ['רבה', 22.5, 23]])
  const held = wordsToCues(ws, 0, 0, 0, env(25000, speech))
  const old = oldCues(held, ws)
  if (JSON.stringify(times(held)) === JSON.stringify(times(old))) fail('the test needs cues that differ')
  const spans = JSON.stringify(ws.map((w) => bleepSpan(w)))
  for (let mask = 1; mask < 256; mask += 7) {
    const b = new Set([0, 1, 2, 3, 4, 5, 6, 7].filter((k) => mask & (1 << k)))
    const both = (cues) => cues.map((c) => [maskCue(c, ws, b, orphansOf(cues, b, ws)), maskWarning(c, ws, b, orphansOf(cues, b, ws))])
    if (JSON.stringify(both(held)) !== JSON.stringify(both(old))) fail('masked text or warning differs for ' + [...b] + ': ' + JSON.stringify(both(held)) + ' vs ' + JSON.stringify(both(old)))
    // a cue deleted (whose first word may be bleeped): the neighbours' times decide which of them takes its words for orphans: it may mask more
    // or warn, never less (only stricter, never weaker)
    for (let d = 0; d < held.length; d++) {
      const rest = (cues) => cues.filter((_, i) => i !== d)
      const w2 = (cues) => rest(cues).map((c) => [maskCue(c, ws, b, orphansOf(rest(cues), b, ws)), maskWarning(c, ws, b, orphansOf(rest(cues), b, ws))])
      // per token: every token the old cue's text masked is masked in the new cue's text too (not only as many)
      const toks = (x) => x.split(/\s+/)
      const weaker = (m, om) => { const a = toks(m), b = toks(om); return a.length !== b.length || b.some((tk, k) => /\*{4}/.test(tk) && !/\*{4}/.test(a[k])) }
      const h = w2(held), o = w2(old)
      h.forEach(([m, wn], i) => { if (weaker(m, o[i][0]) || (o[i][1] && !wn)) fail(`after deleting cue ${d} (bleeped ${[...b]}): new ${JSON.stringify(h)} is weaker than ${JSON.stringify(o)}`) })
    }
  }
  if (JSON.stringify(ws.map((w) => bleepSpan(w))) !== spans) fail('bleep spans changed')
}
// ---- no cue of no length, none out of order, none over the next, whatever the words and the sound (whole sentences and words per subtitle)
let seed = 5
const rnd = () => { seed = (seed + 0x6d2b79f5) >>> 0; let t = seed; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296 }
const randomWords = () => {
  let t = rnd() < 0.3 ? 0 : rnd()
  return W(Array.from({ length: 1 + Math.floor(rnd() * 12) }, (_, i) => {
    if (i) t += rnd() < 0.5 ? 0 : rnd() < 0.7 ? rnd() * 0.2 : 0.3 + rnd() * 1.5
    const len = rnd() < 0.1 ? 0 : rnd() < 0.3 ? 0.02 + rnd() * 0.1 : 0.15 + rnd() * 0.5
    const w = ['w' + i + (rnd() < 0.25 ? '.' : ''), Math.round(t * 1000) / 1000, Math.round((t + len) * 1000) / 1000]
    t += len
    return w
  }))
}
const randomSound = (words) => rnd() < 0.3 ? undefined : env(Math.round((words[words.length - 1].end * (rnd() < 0.2 ? 0.6 : 1) + rnd()) * 1000), words.filter(() => rnd() < 0.9).map((w) => [w.start * 1000 - 100 + rnd() * 200, w.end * 1000 - 100 + rnd() * 200]))
for (let r = 0; r < 4000; r++) {
  const words = randomWords(), mw = Math.floor(rnd() * 4), dur = rnd() < 0.5 ? 0 : words[words.length - 1].end + rnd()
  const c = times(wordsToCues(words, mw, 0, dur, randomSound(words)))
  c.forEach(([a, b], i) => { if (b <= a || (i && a < c[i - 1][1])) fail(`cue ${i} of no length or out of order: ${JSON.stringify(c)} words ${JSON.stringify(words)} per cue ${mw}`) })
}

// ---- a line made by hand: it also takes the words the next subtitle's earlier appearance would leave out
{
  const ws = W([['I', 1, 1.3], ['met', 1.3, 1.7], ['our', 1.7, 2], ['friend', 2, 2.64], ['Dan.', 2.64, 2.74], ['Then', 2.74, 3.1], ['we', 3.1, 3.4], ['left.', 3.4, 4]])
  const made = wordsToCues(ws, 0, 0, 6, env(6000, [[1000, 4000]]))
  same('the next line appears before the short last word is over', [made[1].start < ws[4].start], [true])
  same('the line made by hand takes it all the same', handWords(made.slice(1), ws, made[0].start, made[1].start), [0, 1, 2, 3, 4])
  for (const typed of ['I met our friend Daniel', 'I met our friend D-man', 'I met our friend דני']) {
    const cues = made.slice(1), b = new Set([4])
    const c = { id: 1e6, start: made[0].start, end: cues[0].start, text: typed, wi: handWords(cues, ws, made[0].start, cues[0].start) }
    const all = [c, ...cues]
    if (!maskCue(c, ws, b, orphansOf(all, b, ws)).endsWith('****')) fail('a bleeped short last word typed in another spelling shows: ' + maskCue(c, ws, b, orphansOf(all, b, ws)))
  }
}

// ---- effects that show words one by one: no blank inside a subtitle, every word drawn, a subtitle with no lead as before
// A cue that leaves before its own last word is over still takes the bleeped word said just after it as said under it; one that lasts
// through its own words does not.
{
  const ws = W([['שרון', 0, 0.5], ['ראתה', 0.5, 1], ['את', 1, 1.5], ['רון', 1.5, 2]])
  const shown = (end) => maskCue({ id: 1, start: 0, end, text: 'שרון ראתה רון', wi: [0, 1] }, ws, new Set([3]), [3])
  same('lasts through its words', shown(1), 'שרון ראתה ****')
  same('leaves before its last word is over', shown(0.9), '**** ראתה ****')
}

const { drawCue, cueWordTimes, revealStarts } = lib('subrender.ts')
const { DEFAULT_SUB_STYLE } = lib('substyle.ts')
{
  let drawn
  const ctx = new Proxy({ globalAlpha: 1, measureText: (t) => ({ width: t.length * 10 }), fillText(t) { if (this.globalAlpha > 0.01) drawn.push(t) } }, { get: (o, k) => (k in o ? o[k] : () => ({ addColorStop() {} })), set: (o, k, v) => { o[k] = v; return true } })
  const draw = (c, words, t, effect) => { drawn = []; drawCue(ctx, [c.text], c.start, c.end, t, { ...DEFAULT_SUB_STYLE, effect, shadow: false, outline: 0 }, 1000, 1000, [cueWordTimes(c.text, c.wi, words, c.start, c.end)]); return drawn.join(' ') }
  // 250 ms words one after the other, a short last one
  const ws = W(Array.from({ length: 9 }, (_, i) => ['w' + i + 'x' + (i === 8 ? '.' : ''), 1 + i * 0.25, i === 8 ? 3.08 : 1.25 + i * 0.25]))
  const e = env(5000, [[1000, 3080]])
  for (const effect of ['oneWord', 'wordPop', 'wordFade', 'typewriter', 'letters']) {
    for (const mw of [0, 1, 3]) {
      for (const c of wordsToCues(ws, mw, 0, 5, e)) {
        const seen = new Set()
        for (let t = c.start; t < c.end - 1e-9; t += 0.005) {
          const d = draw(c, ws, t, effect)
          // (A word that fades in is not to be seen at the very moment it starts.)
          if (!d && !(effect === 'wordFade' && t - c.start < 0.01)) fail(`${effect} ${mw}: blank at ${t} in ${c.start}..${c.end}`)
          for (const k of c.wi) if (d.includes('w' + k + (effect === 'letters' ? '' : 'x'))) seen.add(k)
        }
        if (seen.size !== c.wi.length) fail(`${effect} ${mw}: words never drawn: ${c.wi.filter((k) => !seen.has(k))} of ${c.start}..${c.end}`)
      }
    }
  }
  // every word of any subtitle gets its time inside it, in order
  for (let r = 0; r < 3000; r++) {
    const words = randomWords(), mw = Math.floor(rnd() * 4)
    for (const c of wordsToCues(words, mw, 0, 0, randomSound(words))) {
      const s = cueWordTimes(c.text, c.wi, words, c.start, c.end)
      const moved = JSON.stringify(s) !== JSON.stringify(c.wi.map((k) => words[k].start))
      if (s.some((x, i) => x >= c.end || (i && x < s[i - 1]) || (moved && x < c.start - 1e-9))) fail('a word outside its subtitle: ' + JSON.stringify([c.start, c.end, s]))
      if (moved && s[0] !== c.start) fail('the first word does not show with its subtitle: ' + JSON.stringify([c.start, c.end, s]))
    }
  }
  same('no lead, lasting through the last word: as recognized', revealStarts([1, 1.4, 1.9], 2.3, 1, 2.3), [1, 1.4, 1.9])
  same('starting after the first word: the later words still lead', revealStarts([1, 1.4, 1.9], 2.3, 1.2, 3).map((x) => ms(x)), [1200, 1320, 1750])
  same('a lead however late the subtitle starts', revealStarts([1, 1.4, 1.9], 2.3, 0.9, 2.3).map((x) => ms(x)), [900, 1250, 1750])
  same('at most 0.15 s', revealStarts([1, 1.4], 1.8, 0.4, 2).map((x) => ms(x)), [400, 1250])
}

console.log('PASS')
