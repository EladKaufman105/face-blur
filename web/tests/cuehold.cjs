// A subtitle stays on screen through the speech's short pauses (holdEnd, the app's CueHold) and a bleep never reads a cue's start or end:
// the words keep their times, and the bleep spans are made from them. Pure: no browser. The numbers are the owner's clip (a 71 s Hebrew
// voiceover whose subtitles left the screen blank for 1.0 to 1.5 s where the speech paused for 0.3 to 0.5 s).
// Run: node tests/cuehold.cjs
const path = require('path')
const fs = require('fs')
const ts = require('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(__dirname, '../src/lib/subtitles.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText
const mod = { exports: {} }
new Function('module', 'exports', 'require', code)(mod, mod.exports, () => ({}))
const { holdEnd, wordsToCues, bleepSpan, maskCue, maskWarning, orphansOf } = mod.exports
const fail = (m) => { console.error('FAIL', m); process.exit(1) }
const near = (name, got, want) => { if (Math.abs(got - want) > 1e-9) fail(`${name}: ${got} (wanted ${want})`) }
const W = (list) => list.map(([text, start, end]) => ({ text: ' ' + text, start, end }))

// ---- the rule
near('close next cue is waited for', holdEnd(2, 3, 3.4), 3.4)
near('0.99 s is still close', holdEnd(2, 3, 3.99), 3.99)
near('1 s is a real pause', holdEnd(2, 3, 4), 3.5)
near('far next cue', holdEnd(2, 3, 9), 3.5)
near('the last cue', holdEnd(2, 3, undefined), 3.5)
near('a short cue stays 0.8 s', holdEnd(2, 2.1, undefined), 2.8)
near('a short cue is not held over the next', holdEnd(2, 2.1, 2.5), 2.5)
near('overlapping words end before the next starts', holdEnd(2, 3.2, 3), 3)
near('the cap is last', holdEnd(2, 2.05, 2.1), 2.1)
near('the last cue never outlasts the sound', wordsToCues(W([['a', 0, 1.9]]), 0, 0, 2).pop().end, 2)
near('the cap is last, tiny cue', holdEnd(2, 2.05, 2.01), 2.01)

// the cues as they were made before (the end at the last word, at least 0.8 s, never over the next)
const oldCues = (cues, ws) => cues.map((c, i) => {
  const last = Math.max(...c.wi.map((k) => ws[k].end))
  const next = cues[i + 1]?.start ?? Infinity
  return { ...c, end: Math.max(Math.min(Math.max(last, c.start + 0.8), next), c.start + 0.2) }
})

// ---- cues made from words
{
  const ws = W([['a', 0, 0.5], ['b', 0.6, 1.2], ['c.', 1.3, 2.9], ['d', 4, 4.5], ['e', 4.6, 5.2], ['f.', 5.3, 6], ['g', 20, 21], ['h', 22.5, 23]])
  const cues = wordsToCues(ws)
  if (cues.length !== 4) fail('cues: ' + cues.length)
  near('cue 0 end', cues[0].end, 3.4)
  near('cue 1 end', cues[1].end, 6.5)
  near('cue 2 end (1.5 s to the next word)', cues[2].end, 21.5)
  near('last cue', cues[3].end, 23.5)
  for (let i = 0; i < cues.length - 1; i++) if (cues[i].end > cues[i + 1].start) fail('overlap at ' + i)
  near('word start', ws[3].start, 4)
  near('word end', ws[2].end, 2.9)
}
// close cues: words per subtitle are held until just before the next part starts, never over it (a 100 ms word too)
{
  const ws = W([['a', 0, 0.4], ['b', 0.9, 1.3], ['c', 1.8, 2.2], ['d', 2.7, 3.1]])
  const cues = wordsToCues(ws, 1)
  near('part 0', cues[0].end, 0.9)
  near('part 1', cues[1].end, 1.8)
  near('part 2', cues[2].end, 2.7)
  near('last part', cues[3].end, 3.6)
  const short = W([['a', 0, 0.1], ['b', 0.1, 0.2], ['c', 0.2, 0.3], ['d', 0.3, 0.4]])
  const sc = wordsToCues(short, 1)
  for (let i = 0; i < sc.length - 1; i++) if (sc[i].end > sc[i + 1].start + 1e-9 || sc[i].end <= sc[i].start) fail('short words: ' + JSON.stringify(sc.map((c) => [c.start, c.end])))
}

// ---- privacy: the same bleeped words give the same masked texts and warnings with the hold as with the old cue ends
{
  const ws = W([['שלום', 0, 0.5], ['דני', 0.6, 1.2], ['אמר.', 1.3, 2.9], ['לשרון', 4, 4.5], ['ולרון', 4.6, 5.2], ['בבית.', 5.3, 6], ['תודה', 20, 21], ['רבה', 22.5, 23]])
  const held = wordsToCues(ws)
  const old = oldCues(held, ws)
  if (JSON.stringify(held.map((c) => c.end)) === JSON.stringify(old.map((c) => c.end))) fail('the test needs cues that differ')
  const spans = JSON.stringify(ws.map((w) => bleepSpan(w)))
  for (let mask = 1; mask < 256; mask += 7) {
    const b = new Set([0, 1, 2, 3, 4, 5, 6, 7].filter((k) => mask & (1 << k)))
    const both = (cues) => cues.map((c) => [maskCue(c, ws, b, orphansOf(cues, b)), maskWarning(c, ws, b, orphansOf(cues, b))])
    if (JSON.stringify(both(held)) !== JSON.stringify(both(old))) fail('masked text or warning differs for ' + [...b] + ': ' + JSON.stringify(both(held)) + ' vs ' + JSON.stringify(both(old)))
    // a cue deleted (whose first word may be bleeped): a cue held to the next one ends where it starts, so the cue before may take the deleted cue's first
    // word for an orphan of its own: it may mask more or warn, never less (only stricter, never weaker)
    for (let d = 1; d < held.length; d++) {
      const rest = (cues) => cues.filter((_, i) => i !== d)
      const w2 = (cues) => rest(cues).map((c) => [maskCue(c, ws, b, orphansOf(rest(cues), b)), maskWarning(c, ws, b, orphansOf(rest(cues), b))])
      // per token: every token the old cue's text masked is masked in the held cue's text too (not only as many)
      const toks = (x) => x.split(/\s+/)
      const weaker = (m, om) => { const a = toks(m), b = toks(om); return a.length !== b.length || b.some((tk, k) => /\*{4}/.test(tk) && !/\*{4}/.test(a[k])) }
      const h = w2(held), o = w2(old)
      h.forEach(([m, wn], i) => { if (weaker(m, o[i][0]) || (o[i][1] && !wn)) fail(`after deleting cue ${d} (bleeped ${[...b]}): held ${JSON.stringify(h)} is weaker than ${JSON.stringify(o)}`) })
    }
  }
  if (JSON.stringify(ws.map((w) => bleepSpan(w))) !== spans) fail('bleep spans changed')
}
console.log('PASS')
