// Writes the Subtitles feature's iOS fixtures from the web's TypeScript (the reference):
//   ios/ONITTests/Fixtures/subs_logic.json   subtitles.ts: holdEnd, wordsToCues, bleepSpan / bleepRanges / withCovered, dtwSpanMs, normWord,
//                                            parseSrt / toSrt
//   ios/ONITTests/Fixtures/subs_resample.json resample.ts: the Kaiser polyphase resampler (input and output as base64 float32)
// The align / split / cut / repair / dtw vectors are read by the tests straight from shared/vectors (nothing is copied).
//
// Run from the repo root:  node --experimental-strip-types --no-warnings ios/scripts/make_fixtures_subs.mjs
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
const R = await lib('resample.ts')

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
const r3 = (v) => Math.round(v * 1000) / 1000
const pick = (rand, a) => a[Math.floor(rand() * a.length)]

// ---- holdEnd
const hold = []
{
  const rand = rng(5)
  for (let i = 0; i < 120; i++) {
    const start = r3(rand() * 20)
    const lastEnd = r3(start + 0.05 + rand() * 3)
    const nextStart = rand() < 0.3 ? undefined : r3(lastEnd + (rand() < 0.5 ? rand() * 1.4 : rand() * 5))
    hold.push({ start, lastEnd, nextStart: nextStart ?? null, out: r3(S.holdEnd(start, lastEnd, nextStart)) })
  }
}

// ---- wordsToCues
const heb = ['שלום', 'אני', 'רוצה', 'לומר', 'משהו', 'חשוב', 'על', 'הסרטון', 'הזה', 'כי', 'הוא', 'מצחיק', 'מאוד', 'ויפה']
const ends = ['.', '?', '!', '…', '؟', '۔', ',', '']
const cuesCases = []
{
  const rand = rng(9)
  for (let c = 0; c < 70; c++) {
    const n = 1 + Math.floor(rand() * 24)
    let t = r3(rand() * 2)
    const words = []
    for (let i = 0; i < n; i++) {
      const len = r3(0.15 + rand() * 0.5)
      const gap = rand() < 0.15 ? r3(0.7 + rand() * 1.5) : r3(rand() * 0.2)
      const text = pick(rand, heb) + (rand() < 0.2 ? pick(rand, ends) : '')
      const w = { text, start: r3(t + gap), end: r3(t + gap + len) }
      if (rand() < 0.08) w.text = '[music]'
      words.push(w)
      t = w.end
    }
    const maxWords = pick(rand, [0, 0, 1, 3, 5])
    const maxChars = pick(rand, [0, 0, 15, 32])
    const duration = rand() < 0.5 ? 0 : r3(t + rand() * 4)
    const cues = S.wordsToCues(words.map((w) => ({ ...w })), maxWords, maxChars, duration)
    cuesCases.push({ words, maxWords, maxChars, duration, cues: cues.map((q) => ({ start: q.start, end: q.end, text: q.text, wi: q.wi ?? null })) })
  }
}

// ---- bleep spans
const bleepCases = []
{
  const rand = rng(21)
  for (let c = 0; c < 50; c++) {
    const n = 2 + Math.floor(rand() * 10)
    let t = 0
    const words = []
    for (let i = 0; i < n; i++) {
      const collapsed = rand() < 0.2
      const len = collapsed ? 0 : r3(0.1 + rand() * 0.6)
      const w = { text: pick(rand, heb), start: r3(t), end: r3(t + len) }
      if (rand() < 0.3) { w.rs = r3(w.start - rand() * 0.1); w.re = r3(w.end + rand() * 0.15) }
      if (rand() < 0.2) { w.fs = r3(w.start - rand() * 0.2); w.fe = r3(w.end + rand() * 0.2) }
      words.push(w)
      t = w.end + (rand() < 0.5 ? 0 : r3(rand() * 0.3))
    }
    const bleeped = []
    for (let i = 0; i < n; i++) if (rand() < 0.3) bleeped.push(i)
    const set = new Set(bleeped)
    bleepCases.push({
      words, bleeped,
      spans: S.bleepRanges(words, set).map((s) => [s.start, s.end]),
      covered: [...S.withCovered(words, set)].sort((a, b) => a - b),
      single: words.map((w) => { const s = S.bleepSpan(w); return [s.start, s.end] }),
    })
  }
}

// ---- DTW spans
const dtw = []
{
  const rand = rng(33)
  for (let i = 0; i < 80; i++) {
    const first = Math.floor(rand() * 5000), last = first + Math.floor(rand() * 600)
    const comma = rand() < 0.3 ? last + Math.floor(rand() * 300) : -1
    const next = rand() < 0.2 ? null : last + Math.floor(rand() * 700)
    dtw.push({ first, last, comma, next, out: S.dtwSpanMs(first, last, comma, next) })
  }
}

// ---- normWord
const normIn = ['𠀋', '𠀌x', 'וְהַבַּיִת', 'שָׁלוֹם־עוֹלָם', 'كِتَابٌ', 'الْكِتَابُ', 'مُحَمَّدٌ،', 'שָׁלוֹם', 'שלום,', '"בבית"', 'וַ"הוא"', 'ב"ירושלים', 'להיות?', 'Hello!', "it's", 'مَرْحَبًا', 'سلام،', '(כן)', '״כן״', 'ו"כשהוא', "ה'", 'שלום\u200f', '…', '12.5%', 'ABC', "ל'עולם", 'U.S.']
const norm = normIn.map((s) => ({ in: s, out: S.normWord(s) }))

// ---- masking and the warning over text that carries combining marks (niqqud, harakat) and letters outside the BMP.
// The web counts UTF-16 units (`.length`, `slice`) in most places and code points (`[...s]`) in the edit distance; the
// Swift port must give the same answer for every one of these (they are the cases where grapheme clusters, scalars and
// units differ).
const maskCases = []
{
  const lists = [
    ['שָׁלוֹם', 'עוֹלָם', 'בַּיִת', 'גָּדוֹל', 'וְהַבַּיִת', 'לַמָּוֶת'],
    ['مَرْحَبًا', 'كِتَابٌ', 'الْكِتَابُ', 'مُحَمَّدٌ', 'بِسْمِ', 'اللَّهِ'],
    ['𠀋', '𠀌', '𠀍𠀎', '𠀋𠀌𠀍', 'ראיתי', 'את'],
    ['דני', 'שרון', 'ךרם', 'בדני', 'ודני'],
  ]
  const edits = (ws, k) => {
    const w = ws[k]
    const noMarks = w.replace(/[\u0591-\u05C7\u064B-\u065F\u0670]/g, '')
    const chars = [...noMarks]
    const out = [w, noMarks, 'ו' + noMarks, 'ב' + w, w + '!', '"' + w + '"', chars.slice(0, -1).join(''), chars.join('') + chars[chars.length - 1], chars.slice(1).join(''),
      chars.length > 1 ? chars[1] + chars[0] + chars.slice(2).join('') : w, chars.slice(0, -1).join('') + (chars.length ? '𠀌' : ''), '𠀌', 'x' + w]
    return out
  }
  for (const ws of lists) {
    const words = ws.map((text, i) => ({ text, start: i * 0.5, end: i * 0.5 + 0.5 }))
    for (let k = 0; k < ws.length; k++) {
      for (const e of edits(ws, k)) {
        const toks = ws.map((t, i) => (i === k ? e : t))
        for (const wi of [[...ws.keys()], null]) {
          const cue = { text: toks.join(' '), wi, start: 0, end: ws.length * 0.5 }
          const bleeped = [k]
          const masked = S.maskCue({ id: 1, ...cue }, words, new Set(bleeped))
          const warn = S.maskWarning({ id: 1, ...cue }, words, new Set(bleeped))
          maskCases.push({ words, cue, bleeped, others: wi ? [] : [...ws.keys()], masked, warn })
        }
      }
    }
  }
}

// ---- SRT
const srtTexts = [
  '1\n00:00:01,000 --> 00:00:03,500\nשלום עולם\n\n2\n00:00:04,000 --> 00:00:06,250\nשורה אחת\nשורה שתיים\n\n3\n00:01:00,5 --> 00:01:02,0\n<i>עם תגית</i>\n',
  '\ufeff1\r\n00:00:00,000 --> 00:00:01,000\r\nבדיקה\r\n\r\n2\r\n00:00:05,000 --> 00:00:04,000\r\nהפוך\r\n\r\n3\r\n00:00:07.250 --> 00:00:08.500\r\nנקודה\r\n',
  'no cues here',
]
const srtParse = srtTexts.map((t) => ({ text: t.replace(/^\ufeff/, ''), cues: S.parseSrt(t.replace(/^\ufeff/, '')).map((c) => ({ start: c.start, end: c.end, text: c.text })) }))
const srtFormat = [
  [{ id: 1, start: 0, end: 1.2345, text: 'א' }, { id: 2, start: 3661.007, end: 3662, text: 'ב ג' }],
  [{ id: 1, start: 59.9996, end: 60, text: 'x' }],
].map((cues) => ({ cues: cues.map((c) => ({ start: c.start, end: c.end, text: c.text })), out: S.toSrt(cues) }))

writeFileSync(path.join(out, 'subs_logic.json'), JSON.stringify({ hold, cues: cuesCases, bleep: bleepCases, dtw, norm, mask: maskCases, srtParse, srtFormat }))

// ---- resample
const b64 = (f) => Buffer.from(new Uint8Array(f.buffer, f.byteOffset, f.byteLength)).toString('base64')
const rs = []
for (const [rate, secs] of [[44100, 0.25], [48000, 0.25], [8000, 0.2], [16000, 0.1]]) {
  const n = Math.floor(rate * secs)
  const x = new Float32Array(n)
  for (let i = 0; i < n; i++) { const t = i / rate; x[i] = Math.fround(0.5 * Math.sin(2 * Math.PI * (300 + 4000 * t) * t) + 0.2 * Math.sin(2 * Math.PI * 9000 * t)) }
  const y = R.resample(x, rate, 16000)
  rs.push({ inRate: rate, input: b64(x), output: b64(y), count: y.length })
}
writeFileSync(path.join(out, 'subs_resample.json'), JSON.stringify({ cases: rs }))
console.log('subs fixtures written', hold.length, cuesCases.length, bleepCases.length, dtw.length, rs.map((r) => r.count))
