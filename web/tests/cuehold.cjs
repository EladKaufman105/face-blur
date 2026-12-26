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
const { speechOnset, speechEnd, cueAppears, cueLeaves, wordsToCues, bleepSpan, maskCue, maskWarning, orphansOf } = lib('subtitles.ts')
const { quietBelow } = lib('silence.ts')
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
near('words 30 ms apart', cueAppears(1000, 950, 30), 980)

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
    const both = (cues) => cues.map((c) => [maskCue(c, ws, b, orphansOf(cues, b)), maskWarning(c, ws, b, orphansOf(cues, b))])
    if (JSON.stringify(both(held)) !== JSON.stringify(both(old))) fail('masked text or warning differs for ' + [...b] + ': ' + JSON.stringify(both(held)) + ' vs ' + JSON.stringify(both(old)))
    // a cue deleted (whose first word may be bleeped): the neighbours' times decide which of them takes its words for orphans: it may mask more
    // or warn, never less (only stricter, never weaker)
    for (let d = 0; d < held.length; d++) {
      const rest = (cues) => cues.filter((_, i) => i !== d)
      const w2 = (cues) => rest(cues).map((c) => [maskCue(c, ws, b, orphansOf(rest(cues), b)), maskWarning(c, ws, b, orphansOf(rest(cues), b))])
      // per token: every token the old cue's text masked is masked in the new cue's text too (not only as many)
      const toks = (x) => x.split(/\s+/)
      const weaker = (m, om) => { const a = toks(m), b = toks(om); return a.length !== b.length || b.some((tk, k) => /\*{4}/.test(tk) && !/\*{4}/.test(a[k])) }
      const h = w2(held), o = w2(old)
      h.forEach(([m, wn], i) => { if (weaker(m, o[i][0]) || (o[i][1] && !wn)) fail(`after deleting cue ${d} (bleeped ${[...b]}): new ${JSON.stringify(h)} is weaker than ${JSON.stringify(o)}`) })
    }
  }
  if (JSON.stringify(ws.map((w) => bleepSpan(w))) !== spans) fail('bleep spans changed')
}
console.log('PASS')
