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
