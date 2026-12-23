// Writes the iOS fixtures of the Subtitles feature's SPEAKERS and TRANSLATION parts from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/subs_speak.json      speakers.ts: fbank (log mel filterbank of a synthetic signal), assignSpeakers (clustering of
//                                               synthetic embeddings), speakerColor / withSpeakerColor; the worker's per-span embedding
//                                               (mean removal, repeat, windows, sum) with a fake model; the cue <-> speaker assignment
//   ios/ONITTests/Fixtures/subs_translate.json  translate.ts guessLang / autoTarget, subtitles.ts shownText / trVisible / mergeCues, the
//                                               masked texts the translation card sends (maskCue / orphansOf)
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_subs_speak_translate.mjs
import { writeFileSync, mkdirSync } from 'node:fs'
import * as mod from 'node:module'
import { fileURLToPath, pathToFileURL } from 'node:url'
import path from 'node:path'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..')
const out = path.join(root, 'ios/ONITTests/Fixtures')
mkdirSync(out, { recursive: true })
if (mod.registerHooks) mod.registerHooks({ resolve(s, c, next) { try { return next(s, c) } catch (e) { if (s.startsWith('.') && !/\.[a-z]+$/.test(s)) return next(s + '.ts', c); throw e } } })
const lib = (f) => import(pathToFileURL(path.join(root, 'web/src/lib', f)).href)
const SP = await lib('speakers.ts')
const S = await lib('subtitles.ts')
// translate.ts imports ../i18n (the browser's); only its pure helpers are needed, so it is read as text and evaluated below.

function rng(seed) {
  let a = seed >>> 0
  return () => {
    a = (a + 0x6d2b79f5) >>> 0
    let t = a
    t = Math.imul(t ^ (t >>> 15), t | 1)
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61)
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}
const b64 = (f32) => Buffer.from(f32.buffer, f32.byteOffset, f32.byteLength).toString('base64')

// ---------------------------------------------------------------- the synthetic signal (the Swift test builds the same one)
// x[i] = 0.30 sin(2 pi 220 i / 16000) + 0.20 sin(2 pi 1330 i / 16000 + 1) + 0.10 sin(2 pi 3100 i / 16000) + noise, noise from an
// integer LCG (exact in both languages): ((s >>> 8) & 0xffff) / 65536 - 0.5, times 0.05.
function signal(n) {
  const x = new Float32Array(n)
  let s = 12345
  for (let i = 0; i < n; i++) {
    s = (Math.imul(s, 1103515245) + 12345) >>> 0
    const noise = (((s >>> 8) & 0xffff) / 65536 - 0.5) * 0.05
    x[i] = 0.3 * Math.sin((2 * Math.PI * 220 * i) / 16000) + 0.2 * Math.sin((2 * Math.PI * 1330 * i) / 16000 + 1) + 0.1 * Math.sin((2 * Math.PI * 3100 * i) / 16000) + noise
  }
  return x
}

const speak = {}
{
  const pcm = signal(19200) // 1.2 s
  const f1 = SP.fbank(pcm, 0, pcm.length)
  const f2 = SP.fbank(pcm, 4000, 15200) // a span in the middle
  const f3 = SP.fbank(pcm, 0, 300) // too short for a frame
  speak.fbank = [
    { samples: 19200, from: 0, to: 19200, frames: f1.length / SP.BINS, data: b64(f1) },
    { samples: 19200, from: 4000, to: 15200, frames: f2.length / SP.BINS, data: b64(f2) },
    { samples: 19200, from: 0, to: 300, frames: f3.length / SP.BINS, data: '' },
  ]
}

// ---------------------------------------------------------------- clustering
{
  const rand = rng(77)
  const dim = 8
  const gauss = () => { let s = 0; for (let i = 0; i < 6; i++) s += rand(); return (s - 3) * 1.4 }
  // Voices: a strong direction of its own each (cosine near 0 between two speakers), a little of the others' on top.
  const centres = Array.from({ length: 6 }, (_, g) => Array.from({ length: dim }, (_, k) => (k === g ? 4 : 0) + (k === (g + 1) % dim ? 1.2 : 0) + gauss() * 0.3))
  const cases = []
  const make = (name, groups, nulls, count, max) => {
    const embs = groups.map((g, i) => (nulls.includes(i) ? null : centres[g].map((c) => Math.round((c + gauss() * 0.35) * 1e6) / 1e6)))
    const got = SP.assignSpeakers(embs.map((e) => (e ? Float32Array.from(e) : null)), count, max ?? SP.MAX_SPEAKERS)
    cases.push({ name, embs, count, max: max ?? SP.MAX_SPEAKERS, speakers: got })
  }
  make('two speakers alternating', [0, 1, 0, 1, 0, 1, 1, 0], [], null)
  make('three speakers with nulls', [0, 0, 1, 2, 1, 0, 2, 2, 1], [1, 4], null)
  make('leading null', [0, 1, 1, 0], [0], null)
  make('trailing nulls', [2, 2, 1, 0], [2, 3], null)
  make('count 2 of three', [0, 1, 2, 0, 1, 2, 0, 1], [], 2)
  make('count 3', [0, 1, 2, 3, 0, 1, 2, 3, 0], [5], 3)
  make('count 1', [0, 1, 2], [], 1)
  make('count over max', [0, 1, 2, 3, 4, 5], [], 9, 3)
  make('six speakers', [0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5], [], null)
  make('single', [3], [], null)
  make('all null', [0, 1, 2], [0, 1, 2], null)
  make('max 2 forces merge', [0, 1, 2, 3], [], null, 2)
  make('many alike', [0, 0, 0, 0, 1, 1, 1, 1, 0, 0, 1, 1, 2, 2, 2, 0, 1, 2], [3, 9, 15], null)
  speak.cluster = cases
}

// ---------------------------------------------------------------- colours
{
  const cases = []
  const bases = ['#ffffff', '#ffd60a', '#3df2ff', '#FFFFFF']
  const chosenSets = [undefined, [], ['#34e07a'], ['#ffd60a', '#ffd60a'], ['#FFFFFF', '#ff6fb5', '#9b5cff'], ['#34e07a', '#3df2ff', '#ff6fb5', '#ffb020', '#b18cff']]
  for (const base of bases) for (const chosen of chosenSets) {
    const row = { base, chosen: chosen ?? null, colors: [] }
    for (const sp of [undefined, 0, 1, 2, 3, 4, 5, 6]) row.colors.push(SP.speakerColor(base, sp, chosen))
    row.with = [2, 3, 6].map((sp) => ({ speaker: sp, color: '#123456', list: SP.withSpeakerColor(base, chosen, sp, '#123456') }))
    cases.push(row)
  }
  speak.colors = cases
}

// ---------------------------------------------------------------- the worker's per-span embedding, with a fake model
// A transcription of embed() in web/src/workers/speakers.worker.ts (everything but the ONNX call), the model a function of the
// 300 x 80 window: out[k] = sum_t window[t * 80 + k] * (t + 1) / 300 for k < 6.
{
  const T = 300, MIN_FRAMES = 60, MAX_WINDOWS = 6
  const BINS = SP.BINS, RATE = SP.FBANK_RATE
  const fake = (win) => { const v = new Float32Array(6); for (let k = 0; k < 6; k++) { let s = 0; for (let t = 0; t < T; t++) s += win[t * BINS + k] * (t + 1) / T; v[k] = s } return v }
  function embed(pcm, [s, e]) {
    const a = Math.min(pcm.length, Math.max(0, Math.round(s * RATE)))
    const b = Math.min(pcm.length, Math.max(a, Math.round(e * RATE)))
    const f = SP.fbank(pcm, a, b)
    const n = f.length / BINS
    if (n < MIN_FRAMES) return { frames: n, windows: 0, emb: null }
    const mean = new Float32Array(BINS)
    for (let t = 0; t < n; t++) for (let k = 0; k < BINS; k++) mean[k] += f[t * BINS + k]
    for (let k = 0; k < BINS; k++) mean[k] /= n
    for (let t = 0; t < n; t++) for (let k = 0; k < BINS; k++) f[t * BINS + k] -= mean[k]
    const frames = n >= T ? f : Float32Array.from({ length: T * BINS }, (_, i) => f[i % (n * BINS)])
    const total = Math.max(n, T)
    const windows = Math.min(MAX_WINDOWS, 1 + Math.floor((total - T + 149) / 150))
    let acc = null
    for (let w = 0; w < windows; w++) {
      const start = windows === 1 ? 0 : Math.floor(((total - T) * w) / (windows - 1))
      const v = SP.normalizeEmbedding(fake(frames.slice(start * BINS, (start + T) * BINS)))
      if (!acc) acc = new Float32Array(v.length)
      for (let i = 0; i < v.length; i++) acc[i] += v[i]
    }
    return { frames: n, windows, emb: Array.from(acc) }
  }
  // 9 s of the signal: spans of 0.3 s (too short), 1 s (repeated), 3 s, 4 s (two windows), 9 s (six windows), beyond the end, empty.
  const pcm = signal(16000 * 9)
  const spans = [[0.5, 0.8], [1, 2], [0.2, 3.2], [1, 5], [0, 9], [8, 12], [3, 3], [-1, 0.9]]
  speak.embed = { samples: pcm.length, spans: spans.map((sp) => ({ span: sp, ...embed(pcm, sp) })) }
}

// ---------------------------------------------------------------- cue <-> speaker assignment (Speakers.tsx start())
{
  const cases = []
  const make = (name, cues, speakers) => {
    // `sorted` as in the card; `by` = id -> speaker of its place; a cue the answer does not name keeps its speaker.
    const sorted = [...cues].sort((a, b) => a.start - b.start)
    const by = new Map(sorted.map((c, k) => [c.id, speakers[k]]))
    const result = cues.map((c) => by.get(c.id) ?? c.speaker ?? null)
    cases.push({ name, cues, speakers, order: sorted.map((c) => c.id), result })
  }
  make('in order', [{ id: 1, start: 0, end: 1 }, { id: 2, start: 1, end: 2 }, { id: 3, start: 2, end: 3 }], [1, 2, 1])
  make('unsorted', [{ id: 5, start: 4, end: 5 }, { id: 3, start: 0, end: 1 }, { id: 9, start: 2, end: 3 }], [1, 2, 3])
  make('ties keep the list order', [{ id: 1, start: 1, end: 2 }, { id: 2, start: 1, end: 2 }, { id: 3, start: 0, end: 1 }], [2, 1, 3])
  make('answer shorter than the cues (a cue added meanwhile)', [{ id: 1, start: 0, end: 1, speaker: 4 }, { id: 2, start: 1, end: 2 }], [2])
  speak.assign = cases
}
writeFileSync(path.join(out, 'subs_speak.json'), JSON.stringify(speak))

// ================================================================ translation
const tr = {}
// guessLang / autoTarget of translate.ts (copied from the file by pattern: the module imports the browser's i18n).
{
  const src = (await import('node:fs')).readFileSync(path.join(root, 'web/src/lib/translate.ts'), 'utf8')
  const g = src.match(/export function guessLang\(text: string\): string \{([\s\S]*?)\n\}/)[1]
  const guessLang = new Function('text', g)
  const a = src.match(/export const autoTarget = \(from: string\) => (.*)/)[1]
  const autoTarget = new Function('from', 'return ' + a)
  const texts = ['שלום עולם', 'hello world', 'مرحبا بالعالم', 'سلام چطوری', 'گچ', 'hello שלום', 'مرحبا hello', '', '123', 'שלום ي', 'ی', 'Привет', 'شلوم ژ']
  tr.guess = texts.map((t) => ({ text: t, lang: guessLang(t) }))
  tr.auto = ['he', 'en', 'ar', 'fa'].map((f) => ({ from: f, to: autoTarget(f) }))
  // A template's translation (translateCues): the spoken language's code, else the letters' language, and where it goes.
  const spokenCode = new Function('return ' + src.match(/const SPOKEN_CODE: Record<string, string> = (\{.*\})/)[1])()
  const fromExpr = src.match(/const from = \(spoken && SPOKEN_CODE\[spoken\]\) \|\| guessLang\(cues\.map\(\(c\) => c\.text\)\.join\(' '\)\)/)
  if (!fromExpr) throw new Error('translateCues chooses its source another way now: port it')
  tr.template = [null, 'hebrew', 'english', 'arabic', 'persian'].flatMap((spoken) => ['שלום עולם', 'hello world', 'مرحبا', 'سلام چطوری'].map((text) => {
    const from = (spoken && spokenCode[spoken]) || guessLang(text)
    return { spoken, text, from, to: autoTarget(from) }
  }))
}

// shownText / trVisible
{
  const cases = []
  const cs = [
    { text: 'hello', tr: 'שלום' },
    { text: 'hello', tr: 'שלום', trm: 'hello' },
    { text: 'hello x', tr: 'שלום', trm: 'hello' },
    { text: 'hello ****', tr: 'שלום', trm: 'hello ****' },
    { text: 'hello', tr: '', trm: 'hello' },
    { text: 'hello', tr: '  ' },
    { text: 'hello' },
    { text: 'hello', tr: 'שלום', trm: 'old text' },
  ]
  for (const c of cs) for (const masked of ['hello', 'hello ****', 'hello x', 'old text']) for (const show of ['src', 'tr', 'both', undefined]) for (const maskOn of [true, false]) {
    const cue = { id: 1, start: 0, end: 1, ...c }
    cases.push({ cue: c, masked, show: show ?? null, maskOn, shown: S.shownText(cue, masked, show, maskOn), visible: S.trVisible(cue, masked) })
  }
  tr.shown = cases
}

// mergeCues with translations
{
  const cases = []
  const pairs = [
    [{ id: 1, start: 0, end: 1, text: 'a b', tr: 'x', trm: 'a b', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'c d', tr: 'y', trm: 'c ****', wi: [2, 3] }],
    [{ id: 1, start: 0, end: 1, text: 'a b', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'c d', wi: [2, 3] }],
    [{ id: 1, start: 0, end: 1, text: 'a b', tr: 'x', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'c d', wi: [2, 3] }],
    [{ id: 1, start: 0, end: 1, text: 'a b', tr: '', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'c d', tr: '', wi: [2, 3] }],
  ]
  for (const [a, b] of pairs) cases.push({ a, b, merged: S.mergeCues(a, b) })
  tr.merge = cases
}

// What the translation card sends: the cues in time order, each as the video shows it (masked) or as it is.
{
  const cases = []
  const make = (name, words, cues, bleeped) => {
    const set = new Set(bleeped)
    const ordered = [...cues].sort((a, b) => a.start - b.start)
    const orph = S.orphansOf(cues, set)
    const sent = (maskOn) => ordered.map((c) => (maskOn ? S.maskCue(c, words, set, orph) : c.text))
    cases.push({ name, words, cues, bleeped, order: ordered.map((c) => c.id), orphans: orph, maskedOn: sent(true), maskedOff: sent(false) })
  }
  const W = (list) => list.map((t, i) => ({ text: t, start: i * 0.5, end: i * 0.5 + 0.45 }))
  make('no bleeps', W(['hello', 'there', 'my', 'friend']), [{ id: 2, start: 1, end: 2, text: 'my friend', wi: [2, 3] }, { id: 1, start: 0, end: 1, text: 'hello there', wi: [0, 1] }], [])
  make('one bleep', W(['hello', 'Danny', 'my', 'friend']), [{ id: 1, start: 0, end: 1, text: 'hello Danny', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'my friend', wi: [2, 3] }], [1])
  make('hebrew bleep', W(['שלום', 'דני', 'מה', 'שלומך']), [{ id: 1, start: 0, end: 1, text: 'שלום דני', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'מה שלומך', wi: [2, 3] }], [1])
  make('orphan bleep', W(['hello', 'Danny', 'my', 'friend']), [{ id: 1, start: 0, end: 1, text: 'hello', wi: [0] }, { id: 2, start: 1, end: 2, text: 'my friend', wi: [2, 3] }], [1])
  make('text edited after', W(['hello', 'Danny', 'my', 'friend']), [{ id: 1, start: 0, end: 1, text: 'hello Dan', wi: [0, 1] }, { id: 2, start: 1, end: 2, text: 'my friend', wi: [2, 3] }], [1])
  tr.sent = cases
}
writeFileSync(path.join(out, 'subs_translate.json'), JSON.stringify(tr))
console.log('wrote subs_speak.json and subs_translate.json')
