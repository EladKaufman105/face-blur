// Writes ios/ONITTests/Fixtures/subs_privacy.json from the web's TypeScript (the reference): what the masking and the warning say
// for a few edits, with and without cuts (web Editor.tsx calls setWordCuts(words, cutMap) before it masks: a word mostly cut out
// of the video is not "heard"), and for a line before and after it is retimed over an orphaned bleeped word (the cache must see
// the times).
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_subs_privacy.mjs
import { writeFileSync, mkdirSync } from 'node:fs'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const S = await lib('subtitles.ts')
const { CutMap } = await lib('cutmap.ts')

const w = (text, start, end) => ({ text, start, end })
const cue = (id, start, end, text, wi) => ({ id, start, end, text, wi })

const cases = [
  {
    name: 'respelled bleeped name, the heard word is there',
    words: [w('Dana', 0, 0.5), w('Dani', 3, 3.5)],
    bleeped: [0],
    cues: [cue(1, 5, 6, 'Dani', undefined)],
    cuts: [],
  },
  {
    name: 'respelled bleeped name, the heard word is cut out of the video',
    words: [w('Dana', 0, 0.5), w('Dani', 3, 3.5)],
    bleeped: [0],
    cues: [cue(1, 5, 6, 'Dani', undefined)],
    cuts: [[3, 3.5]],
  },
  {
    name: 'the heard word is only partly cut',
    words: [w('Dana', 0, 0.5), w('Dani', 3, 3.5)],
    bleeped: [0],
    cues: [cue(1, 5, 6, 'Dani', undefined)],
    cuts: [[3.4, 3.5]],
  },
  {
    name: 'line before the retime (the bleeped word is far)',
    words: [w('Dana', 1, 1.5), w('Dani', 3, 3.5)],
    bleeped: [0],
    cues: [cue(2, 3, 4, 'Dani', [1])],
    cuts: [],
  },
  {
    name: 'line after the retime over the orphaned bleeped word',
    words: [w('Dana', 1, 1.5), w('Dani', 3, 3.5)],
    bleeped: [0],
    cues: [cue(2, 0.9, 4, 'Dani', [1])],
    cuts: [],
  },
]

for (const c of cases) {
  // A fresh word list per case: the web keys its cuts and its memo on the list object.
  const words = c.words.map((x) => ({ ...x }))
  const cues = c.cues.map((x) => ({ ...x }))
  const bleeped = new Set(c.bleeped)
  S.setWordCuts(words, new CutMap(c.cuts))
  const orphans = S.orphansOf(cues, bleeped)
  c.expect = { masked: {}, warn: {} }
  for (const q of cues) {
    c.expect.masked[q.id] = S.maskCue(q, words, bleeped, orphans)
    c.expect.warn[q.id] = S.maskWarning(q, words, bleeped, orphans)
  }
  c.expect.orphans = orphans
}
writeFileSync(path.join(out, 'subs_privacy.json'), JSON.stringify({ cases }, null, 1))
console.log('subs_privacy.json', cases.map((c) => `${c.name}: warn=${JSON.stringify(c.expect.warn)}`).join('\n'))

// cutCues (the SRT files are in the cut video's time): the web's own function over cues and cuts.
const cutCases = [
  { name: 'no cuts', cuts: [], cues: [cue(1, 0, 2, 'a'), cue(2, 2, 4, 'b')] },
  { name: 'a cut in the middle', cuts: [[1, 2]], cues: [cue(1, 0, 1, 'a'), cue(2, 2, 3, 'b'), cue(3, 3, 5, 'c')] },
  { name: 'a line starts inside a cut', cuts: [[1, 2]], cues: [cue(1, 1.5, 3, 'a')] },
  { name: 'a line cut out entirely', cuts: [[1, 2]], cues: [cue(1, 1.1, 1.9, 'a'), cue(2, 2, 3, 'b')] },
  { name: 'under 0.05 s kept', cuts: [[1, 2]], cues: [cue(1, 0.97, 2.02, 'a'), cue(2, 0.96, 2.0, 'b')] },
  { name: 'two cuts, a line over both, unsorted', cuts: [[1, 2], [4, 5]], cues: [cue(2, 6, 7, 'c'), cue(1, 0.5, 5.5, 'a')] },
]
for (const c of cutCases) {
  const cues = c.cues.map((x) => ({ ...x }))
  c.expect = S.cutCues(cues, new CutMap(c.cuts)).map((q) => ({ id: q.id, start: q.start, end: q.end }))
}
writeFileSync(path.join(out, 'subs_cutcues.json'), JSON.stringify({ cases: cutCases }, null, 1))
console.log('subs_cutcues.json', cutCases.map((c) => `${c.name}: ${JSON.stringify(c.expect)}`).join('\n'))
