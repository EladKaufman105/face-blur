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
const { holdEnd, wordsToCues, bleepSpan } = mod.exports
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
near('overlapping words end where the next starts', holdEnd(2, 3.2, 3), 3)
near('at least 200 ms', holdEnd(2, 2.05, 2.1), 2.2)

// ---- cues made from words
{
  const ws = W([['a', 0, 0.5], ['b', 0.6, 1.2], ['c.', 1.3, 2.9], ['d', 4, 4.5], ['e', 4.6, 5.2], ['f.', 5.3, 6], ['g', 20, 21], ['h', 22.5, 23]])
  const cues = wordsToCues(ws)
  if (cues.length !== 4) fail('cues: ' + cues.length)
  // before: a cue ended at its last word (2.9, and the next started at 4.0: a 1.1 s blank); now the same pause is 1.1 s from the last
  // word, a real pause: half a second past it.
  near('cue 0 end', cues[0].end, 3.4)
  near('cue 1 end', cues[1].end, 6.5)
  near('cue 2 end (1.5 s to the next word)', cues[2].end, 21.5)
  near('last cue', cues[3].end, 23.5)
  for (let i = 0; i < cues.length - 1; i++) if (cues[i].end > cues[i + 1].start) fail('overlap at ' + i)
  // the words are untouched, so are the bleep spans
  near('word start', ws[3].start, 4)
  near('word end', ws[2].end, 2.9)
}
// close cues: words per subtitle (a sentence cut in parts) are held until the next part starts
{
  const ws = W([['a', 0, 0.4], ['b', 0.9, 1.3], ['c', 1.8, 2.2], ['d', 2.7, 3.1]])
  const cues = wordsToCues(ws, 1)
  near('part 0', cues[0].end, 0.9)
  near('part 1', cues[1].end, 1.8)
  near('part 2', cues[2].end, 2.7)
  near('last part', cues[3].end, 3.6)
}

// ---- privacy: the bleep spans are the same with the hold as with the old cue ends
{
  const ws = W([['a', 0, 0.5], ['b', 0.6, 1.2], ['c.', 1.3, 2.9], ['d', 4, 4.5], ['e', 4.6, 5.2], ['f.', 5.3, 6]])
  const before = JSON.stringify(ws.map((w) => bleepSpan(w)))
  wordsToCues(ws)
  const after = JSON.stringify(ws.map((w) => bleepSpan(w)))
  if (before !== after) fail('bleep spans changed: ' + before + ' / ' + after)
  // and they do not read the cue: cues with different times give the same spans
  const a = wordsToCues(ws)
  const b = a.map((c) => ({ ...c, start: c.start - 0.3, end: c.end + 0.7 }))
  if (JSON.stringify(a.map((c) => c.wi)) !== JSON.stringify(b.map((c) => c.wi))) fail('words per cue changed')
  if (JSON.stringify(ws.map((w) => bleepSpan(w))) !== before) fail('bleepSpan reads the cue')
}
console.log('PASS')
