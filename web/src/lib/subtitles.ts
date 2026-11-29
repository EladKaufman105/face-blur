import type { CutMap } from './cutmap'
import { DTW_LEAD_MS, DTW_MIN_TAIL_MS, DTW_NEXT_GAP_MS, DTW_TAIL_MS, WORD_JOIN_GAP_MS, WORD_LONG_MS_PER_LETTER, WORD_NEED_MS_PER_LETTER, WORD_SHORT_FLOOR_MS, WORD_SHORT_MS_PER_LETTER } from '../gen/bleep.ts'
// Subtitles: words from speech recognition -> cues, how they look, drawing them, and SRT.

export interface Word { start: number; end: number; text: string; /** What the recognizer gave when [start]/[end] were mended (see [repairWordTimes]). */ rs?: number; re?: number; /** The time a collapsed word gets from the word after it alone (no backward share): a bleep covers it too. */ fs?: number; fe?: number }
export interface Cue {
  id: number
  start: number
  end: number
  text: string
  /** Its translation, if it was translated. */
  tr?: string
  /** Who says it (1..; none: like speaker 1). */
  speaker?: number
  /**
   * The words this subtitle holds: their indices in the recording's word list, in the order of the text (as the app, where a
   * subtitle's words are its text's words). Split shares them out, merge joins them, moving an edge keeps them, a subtitle
   * imported from a file has none. Which words are bleeped, and so masked in the text, goes by these - never by time.
   */
  wi?: number[]
  /**
   * The text its translation was made from (the masked text, as the video shows it). The translation shows only while that is
   * what the subtitle shows now (see [trVisible]); with no bleeped words that is the text itself.
   */
  trm?: string
}

/** The words of [c] (indices into the word list). */
export const cueWi = (c: Cue): number[] => c.wi ?? []

/** The shortest a subtitle can be made by hand (as the app: 100 ms). */
export const MIN_CUE = 0.1

/** [c] with its edge moved to [at] (clamped to the video and the neighbours [lo], [hi]); its words are kept. */
export function retimeCue(c: Cue, start: boolean, at: number, lo: number, hi: number): Cue {
  if (start) return { ...c, start: Math.max(lo, Math.min(c.end - MIN_CUE, at)) }
  return { ...c, end: Math.min(hi, Math.max(c.start + MIN_CUE, at)) }
}

/** The room [c] has to move its edges in: the end of the one before it and the start of the one after (or the video's ends). */
export function cueRoom(cues: Cue[], c: Cue, duration: number): [number, number] {
  let lo = 0, hi = duration
  for (const x of cues) {
    if (x.id === c.id) continue
    if (x.end <= c.start + 0.001) lo = Math.max(lo, x.end)
    else if (x.start >= c.end - 0.001) hi = Math.min(hi, x.start)
  }
  return [lo, hi]
}

/**
 * [a] and the cue after it as one: the text and the words of both. The translation is joined with the texts it was made
 * from, so it shows only if the masked text of the result is what they make together (see [trVisible]).
 */
export function mergeCues(a: Cue, b: Cue): Cue {
  const tr = a.tr || b.tr ? [a.tr ?? '', b.tr ?? ''].join(' ').trim() : undefined
  const merged: Cue = { ...a, end: b.end, text: (a.text + ' ' + b.text).trim(), tr, wi: [...cueWi(a), ...cueWi(b)] }
  if (tr !== undefined) merged.trm = [a.trm ?? a.text, b.trm ?? b.text].join(' ').trim()
  else delete merged.trm
  return merged
}

export type { SubShow, SubStyle } from './substyle'
export { DEFAULT_SUB_STYLE } from './substyle'
import type { SubShow } from './substyle'

export const LANGUAGES: [string | null, string][] = [[null, 'אוטומטי'], ['hebrew', 'עברית'], ['arabic', 'ערבית'], ['english', 'אנגלית'], ['persian', 'פרסית']]

const PAUSE = 0.7
const MAX_CHARS = 64
let nextCue = 1

export function isNoise(t: string) {
  const s = t.trim()
  return !s || (s.startsWith('[') && s.endsWith(']')) || (s.startsWith('(') && s.endsWith(')')) || !/[\p{L}\p{N}]/u.test(s)
}

/**
 * Words -> cues, as the Android app makes them: a new one after . ? ! or a pause, or when it
 * would grow past 64 characters ([maxWords]: also after that many words, evenly). At least 0.8 s
 * on screen, no overlaps.
 */
export function wordsToCues(words: Word[], maxWords = 0, maxChars = 0): Cue[] {
  // Each word with its place in [words]: a subtitle keeps these.
  const sorted = words.map((w, i) => ({ w, i })).filter((x) => !isNoise(x.w.text)).sort((a, b) => a.w.start - b.w.start)
  const groups: { w: Word; i: number }[][] = []
  let cur: { w: Word; i: number }[] = []
  let chars = 0
  sorted.forEach((x, i) => {
    cur.push(x)
    chars += x.w.text.trim().length + 1
    const next = sorted[i + 1]?.w
    const end = /[.?!…؟۔]$/.test(x.w.text.trim())
    const pause = next !== undefined && next.start - x.w.end > PAUSE
    const full = next !== undefined && chars + next.text.trim().length > MAX_CHARS
    if (!next || end || pause || full) {
      groups.push(cur)
      cur = []
      chars = 0
    }
  })
  if (maxWords > 0) {
    // Each sentence in nearly equal parts of at most [maxWords].
    const split: typeof groups = []
    for (const g of groups) {
      const parts = Math.ceil(g.length / maxWords)
      const size = Math.ceil(g.length / parts)
      for (let i = 0; i < g.length; i += size) split.push(g.slice(i, i + size))
    }
    groups.splice(0, groups.length, ...split)
  } else if (maxChars > 0) {
    // Each sentence cut before the word that would pass [maxChars] (as the app's split by characters).
    const split: typeof groups = []
    for (const g of groups) {
      let part: typeof g = []
      let len = 0
      for (const x of g) {
        const n = x.w.text.trim().length
        const add = len === 0 ? n : len + 1 + n
        if (len > 0 && add > maxChars) { split.push(part); part = [x]; len = n }
        else { part.push(x); len = add }
      }
      if (part.length) split.push(part)
    }
    groups.splice(0, groups.length, ...split)
  }
  return groups.map((g, i) => {
    const a = g[0].w.start
    const nextStart = groups[i + 1]?.[0].w.start ?? Infinity
    const b = Math.min(Math.max(g[g.length - 1].w.end, a + 0.8), nextStart)
    return { id: nextCue++, start: a, end: Math.max(b, a + 0.2), text: g.map((x) => x.w.text.trim()).join(' '), wi: g.map((x) => x.i) }
  })
}

/**
 * Subtitles saved before they carried their words (or made by hand): each gets the words that were inside its time stretch
 * (as it was then), once. Those that already have words are as they are.
 */
export function migrateCues(cues: Cue[], words: Word[]): Cue[] {
  if (cues.every((c) => c.wi !== undefined)) return cues
  // A word goes to the first subtitle (by time) whose stretch has it, never to two.
  const taken = new Set<number>()
  const order = [...cues].sort((a, b) => a.start - b.start)
  const got = new Map<number, number[]>()
  for (const c of order) {
    if (c.wi !== undefined) { for (const k of c.wi) taken.add(k); continue }
    const { ws, we } = c as Cue & { ws?: number; we?: number }
    const a = (ws ?? c.start) - 0.01, b = we ?? c.end
    const mine = words.map((w, k) => (!taken.has(k) && w.start >= a && w.start < b && !isNoise(w.text) ? k : -1)).filter((k) => k >= 0)
    for (const k of mine) taken.add(k)
    got.set(c.id, mine)
  }
  return cues.map((c) => {
    if (c.wi !== undefined) return c
    const { ws, we, ...rest } = c as Cue & { ws?: number; we?: number }
    return { ...rest, wi: got.get(c.id) ?? [] }
  })
}

export function newCueId() {
  return nextCue++
}

/** New subtitles get ids after [cues]' (a project opened again). */
export function reserveCueIds(cues: Cue[]) {
  for (const c of cues) nextCue = Math.max(nextCue, c.id + 1)
}

export function cueAt(cues: Cue[], t: number): Cue | null {
  for (const c of cues) if (t >= c.start && t < c.end) return c
  return null
}

function srtTime(t: number) {
  const ms = Math.max(0, Math.round(t * 1000))
  const h = Math.floor(ms / 3600000), m = Math.floor(ms / 60000) % 60, s = Math.floor(ms / 1000) % 60
  const pad = (n: number, l = 2) => String(n).padStart(l, '0')
  return `${pad(h)}:${pad(m)}:${pad(s)},${pad(ms % 1000, 3)}`
}

/** Whether most of [a, b) is cut (as the app's cutCovers). */
const covers = (cuts: CutMap, a: number, b: number) => b > a && (b - a - cuts.kept(a, b)) * 2 >= b - a

/** A spoken word's stretch as the recognizer gave it, for cutting (a word without a length gets the app's 80 ms): a mended time could cut part of the word before. */
export const wordSpan = (w: Word): [number, number] => [w.rs ?? w.start, Math.max(w.re ?? w.end, (w.rs ?? w.start) + 0.08)]

/** A spoken word's mended stretch (what the subtitles show and the masking goes by): see [repairWordTimes]. */
export const mendedSpan = (w: Word): [number, number] => [w.start, Math.max(w.end, w.start + 0.08)]

/**
 * [cues] (raw: the spoken text and its words, not what shows) with the words cut out of the video taken out, as the app's exportCues:
 * a partly cut subtitle loses its cut words (and its translation, which is not aligned to them), one with no word left goes.
 * Times stay the source's. A word is cut when most of its span is. See [goneTokens] for how the words are found. Line breaks of the
 * text stay, and the subtitle's words list ([Cue.wi]) loses the cut words.
 * [textOf]: the text to keep the tokens of (default: the cue's own), when it has the same tokens as the raw text, one for one: the
 * masked text, whose masking was decided on the whole subtitle (what the preview shows), is cut here and never masked again.
 */
export function dropCutWords(cues: Cue[], cuts: CutMap, words: Word[] = [], textOf?: (c: Cue) => string): Cue[] {
  // The text swapped for the masked one keeps what the translation was made from (so it shows only where it can't give a word away).
  const as = (c: Cue, text: string): Cue => (text === c.text ? c : { ...c, text, trm: c.tr ? (c.trm ?? c.text) : c.trm })
  if (cuts.empty) return textOf ? cues.map((c) => as(c, textOf(c))) : cues
  const out: Cue[] = []
  for (const c of cues) {
    const full = textOf ? textOf(c) : c.text
    const toks = tokensOf(c.text)
    const r = cutTokens(c, toks.map((x) => x.t), words, cuts)
    if (r === null) { out.push(as(c, full)); continue }
    const wi = c.wi === undefined ? undefined : cueWi(c).filter((k) => !r.goneWi.has(k))
    if (r.gone.size === 0) { out.push({ ...as(c, full), wi: r.goneWi.size > 0 ? wi : c.wi }); continue }
    const shown = tokensOf(full)
    const keep = toks.map((_, i) => i).filter((i) => !r.gone.has(i))
    if (keep.length === 0) continue
    // (The shown text has the raw text's tokens; if it somehow has not, the raw text is cut instead.)
    const base = shown.length === toks.length ? full : c.text
    const bt = shown.length === toks.length ? shown : toks
    let text = ''
    keep.forEach((i, j) => { text += (j > 0 ? base.slice(i > 0 ? bt[i - 1].i + bt[i - 1].t.length : 0, bt[i].i) : '') + bt[i].t })
    out.push({ ...c, text, tr: undefined, trm: undefined, wi })
  }
  return out
}

/** [cues] in the cut video's time (a subtitle cut out entirely is left out); [words] given: [dropCutWords] first (raw cues only). */
export function cutCues(cues: Cue[], cuts: CutMap, words?: Word[]): Cue[] {
  if (cuts.empty) return cues
  const out: Cue[] = []
  for (const c of [...(words ? dropCutWords(cues, cuts, words) : cues)].sort((a, b) => a.start - b.start)) {
    const kept = cuts.kept(c.start, c.end)
    if (kept < 0.05) continue
    const from = cuts.isCut(c.start) ? cuts.cutEnd(c.start) : c.start
    const start = cuts.out(from)
    out.push({ ...c, start, end: start + kept })
  }
  return out
}

/** The index of the first word of [words] (in time order) that starts at or after [t]. */
function firstStartingAt(words: Word[], t: number): number {
  let lo = 0, hi = words.length
  while (lo < hi) { const m = (lo + hi) >> 1; if (words[m].start < t) lo = m + 1; else hi = m }
  return lo
}

/** [goneTokens], or null when no cut touches the subtitle: neither its time nor the span of any of its words (a retimed one may hold words outside its time). */
export function cutTokens(c: Cue, toks: string[], words: Word[], cuts: CutMap): { gone: Set<number>; goneWi: Set<number> } | null {
  if (cuts.empty) return null
  let lo = c.start, hi = c.end
  for (const k of cueWi(c)) if (words[k]) { const [a, b] = wordSpan(words[k]); lo = Math.min(lo, a); hi = Math.max(hi, b) }
  if (cuts.kept(lo, hi) >= hi - lo) return null
  return goneTokens(c, toks, words, cuts)
}

/**
 * Which of [toks] (the words of [c]'s text) are cut out of the video (indices), and which of the subtitle's words went with them.
 * The tokens are aligned to the words by [alignCue] (the same alignment that masks): a token aligned to a cut word goes; a cut word
 * the user already removed from the text is ignored; one that may have been respelled takes its near-respelling token with it; no token
 * aligned to an uncut word ever goes.
 * An imported subtitle has no words of its own: the recognized words inside its time stand in for them; with none recognized there,
 * its time is spread over its words by length and only a word wholly inside a cut goes (a cut in a pause leaves it as it is).
 */
function goneTokens(c: Cue, toks: string[], words: Word[], cuts: CutMap): { gone: Set<number>; goneWi: Set<number> } {
  const gone = new Set<number>(), goneWi = new Set<number>()
  const none = { gone, goneWi }
  const wi = cueWi(c).filter((k) => words[k])
  const own = wi.length > 0
  // A cleared subtitle holds no word: its cut words just leave its list.
  if (toks.length === 0) { for (const k of wi) { const [a, b] = wordSpan(words[k]); if (covers(cuts, a, b)) goneWi.add(k) } return none }
  let of = wi
  if (!own) {
    // The recognized words inside the cue's time (by binary search: words are in time order).
    of = []
    for (let k = firstStartingAt(words, c.start - 30); k < words.length && wordSpan(words[k])[0] < c.end; k++) {
      const [ra, rb] = wordSpan(words[k])
      const mid = (ra + rb) / 2
      if (mid >= c.start && mid < c.end && !isNoise(words[k].text)) of.push(k)
    }
  }
  if (of.length > 0) {
    // (An imported subtitle has no words of its own: only the same text or a prefix form of it is a match, no respelling or stretch.)
    const al = alignCue(toks, of, words, own)
    // An imported subtitle whose text shares no word (or prefix form of one) with those said may be in another language: kept as it is.
    if (!own && !al.exact && !al.tok.some((q, i) => q >= 0 && !al.weak.has(q))) return none
    of.forEach((k, q) => {
      const [a, b] = wordSpan(words[k])
      if (!covers(cuts, a, b)) return
      const p = al.word[q] >= 0 ? al.word[q] : (al.near.get(q) ?? -1)
      if (p >= 0) gone.add(p)
      if (own) goneWi.add(k)
    })
    return none
  }
  const total = toks.reduce((n, w) => n + w.length + 1, 0)
  let at = c.start
  toks.forEach((w, i) => {
    const len = ((w.length + 1) / total) * (c.end - c.start)
    if (len > 0 && cuts.kept(at, at + len) < len * 0.1) gone.add(i)
    at += len
  })
  return none
}

/** Subtitles from an SRT file (times in seconds; HTML-like tags dropped). */
export function parseSrt(text: string): Cue[] {
  const out: Cue[] = []
  const time = (h: string, m: string, s: string, ms: string) => Number(h) * 3600 + Number(m) * 60 + Number(s) + Number(ms.padEnd(3, '0')) / 1000
  for (const block of text.replace(/\r/g, '').split(/\n\s*\n/)) {
    const lines = block.split('\n').filter((l) => l.trim())
    const k = lines.findIndex((l) => l.includes('-->'))
    if (k < 0) continue
    const m = lines[k].match(/(\d+):(\d+):(\d+)[,.](\d+)\s*-->\s*(\d+):(\d+):(\d+)[,.](\d+)/)
    if (!m) continue
    const body = lines.slice(k + 1).join('\n').replace(/<[^>]+>/g, '').trim()
    if (!body) continue
    const start = time(m[1], m[2], m[3], m[4]), end = time(m[5], m[6], m[7], m[8])
    if (end > start) out.push({ id: nextCue++, start, end, text: body.replace(/\n/g, ' ') })
  }
  return out.sort((a, b) => a.start - b.start)
}

export function toSrt(cues: Cue[]): string {
  return cues.map((c, i) => `${i + 1}\n${srtTime(c.start)} --> ${srtTime(c.end)}\n${c.text}\n`).join('\n')
}

/**
 * What the video shows of [c] ([text]: its text with the bleeped words masked): the text, the translation or both. The
 * translation shows only where it can't give a masked word away (see [trVisible]; [maskOn] false: the words show as said).
 */
export function shownText(c: Cue, text: string, show: SubShow | undefined, maskOn = true): string {
  const tr = c.tr?.trim()
  if (!tr || !show || show === 'src') return text
  if (maskOn && !trVisible(c, text)) return text
  return show === 'tr' ? tr : text + '\n' + tr
}

/** Whether [c]'s translation may show next to [masked] (what the subtitle shows now): it was made from exactly that text. */
export const trVisible = (c: Cue, masked: string) => !c.tr || (c.trm ?? c.text) === masked

/** A word as compared: NFC, no zero-width marks, no Hebrew points or Arabic diacritics, the punctuation around it gone, lower case. */
export const normWord = (w: string) =>
  w.normalize('NFC')
    .replace(/[­​-‏‪-‮⁠-⁤﻿]/g, '')
    .replace(/[֑-ׇֽֿׁׂًׅׄ-ٰٟـ]/g, '')
    .replace(/^[^\p{L}\p{N}\p{M}]+|[^\p{L}\p{N}\p{M}]+$/gu, '')
    .toLowerCase()

const HEBREW_PREFIX = 'ובכלמשה'
/** The forms of a token that count as a bleeped word: itself, and without one or two Hebrew prefix letters (ו, ה, ב, כ, ל, מ, ש). */
function forms(norm: string): string[] {
  const out = [norm]
  if (/^[֐-׿]/.test(norm)) {
    if (norm.length > 2 && HEBREW_PREFIX.includes(norm[0])) out.push(norm.slice(1))
    if (norm.length > 3 && HEBREW_PREFIX.includes(norm[0]) && HEBREW_PREFIX.includes(norm[1])) out.push(norm.slice(2))
  }
  return out
}

/** What a token must match to count as a bleeped word of [text]: its normalized text (a word with no letters: itself). */
const keyOf = (text: string) => normWord(text) || 'raw:' + text.trim()

/**
 * Whether [token] is a bleeped word with the [keys] (the keys of their texts). A token joined with a hyphen or a maqaf,
 * "ו-כלב", counts by each of its parts too.
 */
function hit(token: string, keys: Set<string>): boolean {
  const n = normWord(token)
  if (n === '') return keys.has('raw:' + token.trim())
  return [n, ...n.split(/[-־]+/).map(normWord).filter(Boolean)].some((p) => forms(p).some((f) => keys.has(f)))
}

export const tokensOf = (text: string) => [...text.matchAll(/\S+/g)].map((m) => ({ t: m[0], i: m.index! }))

/** The bleeped words that no subtitle holds (a subtitle was deleted): they are still said, so a subtitle made by hand over them masks them too. */
export function orphansOf(cues: Cue[], bleeped: Set<number>, words?: Word[]): number[] {
  if (bleeped.size === 0) return []
  const owned = new Set<number>()
  // With the recording's [words]: a bleeped word its own subtitle no longer says (no token, or only a weak one that does not look like it) is not held there; other subtitles treat it as an orphan.
  const b = words ? withCovered(words, bleeped) : bleeped
  for (const c of cues) {
    const wi = cueWi(c)
    const gone = words ? new Set(displaced(c.text, wi, words, b)) : null
    for (const k of wi) if (!gone || !gone.has(k)) owned.add(k)
  }
  return [...b].filter((k) => !owned.has(k))
}

/** The bleeped words of [wi] that [text] no longer says (no token, or only a weak one that does not look like it) (the app's `Align.displaced`). */
export function displaced(text: string, wi: number[], words: Word[], bleeped: Set<number>): number[] {
  if (!wi.some((k) => bleeped.has(k))) return []
  const tokens = tokensOf(text)
  const al = alignCue(tokens.map((x) => x.t), wi, words)
  if (al.exact) return []
  return wi.filter((k, q) => bleeped.has(k) && !!words[k] && (al.word[q] < 0 || (al.weak.has(q) && !looksLike(tokens[al.word[q]].t, normWord(words[k].text)))))
}

/** The words with no subtitle yet that start inside [start, end] (what a subtitle made by hand there holds). */
export function unownedIn(cues: Cue[], words: Word[], start: number, end: number): number[] {
  const owned = new Set<number>()
  for (const c of cues) for (const k of cueWi(c)) owned.add(k)
  return words.map((w, k) => (!owned.has(k) && !isNoise(w.text) && w.start >= start - 0.01 && w.start < end ? k : -1)).filter((k) => k >= 0)
}

/** Whether [a] looks like a respelling of [b]: not the same, and they start alike (3 letters, or the shorter one whole). */
function near(a: string, b: string): boolean {
  if (!a || !b || a === b) return false
  const n = Math.min(3, a.length, b.length)
  return a.slice(0, n) === b.slice(0, n)
}

/** A respelling that counts for alignment: [near], and not for the shortest words (a one-letter word is "near" anything). */
const alignNear = (a: string, b: string) => Math.min(a.length, b.length) >= 3 && near(a, b)

/** How a token's text goes with a word's text: 3 the same, 2 a prefix or maqaf form of it, 1 a near respelling, 0 not at all. */
function pairScore(t: { key: string; forms: Set<string>; norm: string; parts: string[] }, w: { key: string; norm: string }): number {
  if (t.key === w.key) return 3
  if (t.forms.has(w.key)) return 2
  return w.norm && [t.norm, ...t.parts].some((p) => p && alignNear(p, w.norm)) ? 1 : 0
}

/** Whether [token] looks like a respelling of the word with the normalized text [w]: the token, or a part of it joined with a hyphen or a maqaf, starts like it. */
const looksLike = (token: string, w: string) => !!w && [normWord(token), ...normWord(token).split(/[-־]+/).map(normWord)].some((p) => near(p, w) || (p.length >= 2 && w.length >= 2 && editDistance(p, w) <= (w.length >= 4 ? 2 : 1)))

/** The number of letters to change, add or take out to turn [a] into [b]. */
function editDistance(a: string, b: string): number {
  const x = [...a], y = [...b]
  let prev = Array.from({ length: y.length + 1 }, (_, j) => j)
  for (let i = 1; i <= x.length; i++) {
    const cur = [i]
    for (let j = 1; j <= y.length; j++) cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x[i - 1] === y[j - 1] ? 0 : 1))
    prev = cur
  }
  return prev[y.length]
}

/** What a token is as compared (see [pairScore]); its forms are the ones [hit] accepts. */
function tokenInfo(token: string) {
  const norm = normWord(token)
  const fs = new Set<string>()
  if (norm === '') fs.add('raw:' + token.trim())
  else for (const p of [norm, ...norm.split(/[-־]+/).map(normWord).filter(Boolean)]) for (const f of forms(p)) fs.add(f)
  return { key: keyOf(token), forms: fs, norm, parts: norm.split(/[-־]+/).map(normWord).filter((p) => p && p !== norm) }
}

export interface Align {
  /** The tokens are the words one for one and each says its word: the text is as said. */
  exact: boolean
  /** The word (its place in [of]) each token goes with, or -1: a token the user added. */
  tok: number[]
  /** The token each word (by its place in the list) goes with, or -1: the user took it out, or respelled it beyond telling. */
  word: number[]
  /** A word with no token while a token it may have been respelled to is left over: that token (by the word's place). */
  near: Map<number, number>
  /** The words (by place) whose token is only a near respelling or a stretch pairing: not the word's text, nor a prefix form of it. */
  weak: Set<number>
  /** The words (by place) whose token is a prefix or maqaf form of the word's text, not the text itself. */
  form: Set<number>
}

/**
 * The one alignment of a subtitle's tokens to its words [of] (indices into [words]), for masking and for cutting alike.
 * Exact when every token says its own word (then by place). Otherwise the best order-keeping match of the texts: the same text
 * before a prefix or maqaf form before a near respelling, equal words in the order they come (the first with the first).
 * A stretch where as many tokens as words are left over is a respelling in place (paired in order). A word left with no token is "taken out" by the user, unless a token that no word has looks like it ([Align.near]: uncertain).
 */
export function alignCue(tokens: string[], of: number[], words: Word[], loose = true): Align {
  const n = tokens.length, m = of.length
  const tok = new Array<number>(n).fill(-1), word = new Array<number>(m).fill(-1)
  const near = new Map<number, number>()
  const weak = new Set<number>(), form = new Set<number>()
  const wi = of.map((k) => (words[k] ? { key: keyOf(words[k].text), norm: normWord(words[k].text) } : null))
  if (n === m && wi.every((w, p) => w && w.key === keyOf(tokens[p]))) {
    for (let p = 0; p < n; p++) tok[p] = word[p] = p
    return { exact: true, tok, word, near, weak, form }
  }
  const ti = tokens.map(tokenInfo)
  // f[i][j]: the best total for tokens i.. and words j.. (walked forward from the start, so equal words match first with first).
  const f: number[][] = Array.from({ length: n + 1 }, () => new Array<number>(m + 1).fill(0))
  const sc: number[][] = Array.from({ length: n }, (_, i) => of.map((_, j) => (wi[j] ? (loose ? pairScore(ti[i], wi[j]!) : pairScore(ti[i], wi[j]!) >= 2 ? pairScore(ti[i], wi[j]!) : 0) : 0)))
  for (let i = n - 1; i >= 0; i--) for (let j = m - 1; j >= 0; j--) f[i][j] = Math.max(f[i + 1][j], f[i][j + 1], sc[i][j] > 0 ? f[i + 1][j + 1] + sc[i][j] : 0)
  for (let i = 0, j = 0; i < n && j < m;) {
    if (sc[i][j] > 0 && f[i][j] === f[i + 1][j + 1] + sc[i][j]) { tok[i] = j; word[j] = i; if (sc[i][j] === 1) weak.add(j); if (sc[i][j] === 2) form.add(j); i++; j++ }
    else if (f[i][j] === f[i + 1][j]) i++
    else j++
  }
  const mono = tok.map((q, i) => (q >= 0 ? i : -1)).filter((i) => i >= 0)
  const monoWord = mono.map((i) => tok[i])
  // A word still without a token whose text is in one that no word has (the text was reordered): out of order, the same text first.
  for (const minScore of [3, 2]) {
    for (let q = 0; q < m; q++) {
      if (word[q] >= 0 || !wi[q]) continue
      const i = tok.findIndex((x, i) => x < 0 && pairScore(ti[i], wi[q]!) === minScore)
      if (i >= 0) { tok[i] = q; word[q] = i; if (minScore === 2) form.add(q) }
    }
  }
  // A stretch between two matches where as many tokens as words are left over: each was respelled in place (the first with the first).
  const anchors = [-1, ...mono, n]
  for (let a = 0; a + 1 < anchors.length; a++) {
    const i0 = anchors[a] + 1, i1 = anchors[a + 1]
    const j0 = a === 0 ? 0 : monoWord[a - 1] + 1, j1 = a + 2 === anchors.length ? m : monoWord[a]
    const ts: number[] = [], ws_: number[] = []
    for (let i = i0; i < i1; i++) if (tok[i] < 0) ts.push(i)
    for (let j = j0; j < j1; j++) if (word[j] < 0 && wi[j]) ws_.push(j)
    if (loose && ts.length > 0 && ts.length === ws_.length) ts.forEach((i, x) => { tok[i] = ws_[x]; word[ws_[x]] = i; weak.add(ws_[x]) })
  }
  const taken = new Set<number>()
  word.forEach((p, q) => {
    if (!loose || p >= 0 || !wi[q]) return
    const i = tok.findIndex((x, i) => x < 0 && !taken.has(i) && !!wi[q]!.norm && ti[i].norm !== '' && pairScore(ti[i], wi[q]!) === 1)
    if (i >= 0) { taken.add(i); near.set(q, i) }
  })
  return { exact: false, tok, word, near, weak, form }
}

/**
 * Which tokens of [cue] are masked, and whether a bleeped word may show.
 * The tokens are aligned to the subtitle's words by [alignCue]: while the text is as said, a bleeped word's token is masked by place.
 * Once it was edited, a token aligned to a bleeped word is masked, and so is every token that says what a bleeped word of the
 * subtitle said. A bleeped word whose token is not its text or a prefix form of it (it was taken out, respelled, or only paired by
 * its place), or a count that no longer holds a word's text, may show: [warn], which blocks the export until it is checked.
 * [orphans]: bleeped words in no subtitle; those that start inside the cue's time count as its own, by text.
 */
const coveredMemo = new WeakMap<Word[], WeakMap<Set<number>, Set<number>>>()
/**
 * The bleeped words and every word whose own (mended) time is mostly under a bleep: a bleep covers a word's recognized time too,
 * which can reach into the word next to it, and a word that is heard as a beep is masked, as in the app (`EditModel.bleepedWords`).
 */
export function withCovered(words: Word[], bleeped: Set<number>): Set<number> {
  if (bleeped.size === 0) return bleeped
  let by = coveredMemo.get(words)
  if (!by) coveredMemo.set(words, (by = new WeakMap()))
  const hit = by.get(bleeped)
  if (hit) return hit
  const w = repairWordTimes(words)
  const rs: { start: number; end: number }[] = []
  for (const r of bleepRanges(words, bleeped)) {
    const last = rs[rs.length - 1]
    if (last && r.start <= last.end) last.end = Math.max(last.end, r.end)
    else rs.push({ ...r })
  }
  const out = new Set(bleeped)
  w.forEach((x, k) => {
    if (out.has(k)) return
    const [a, b] = mendedSpan(x)
    let c = 0
    for (const r of rs) c += Math.max(0, Math.min(b, r.end) - Math.max(a, r.start))
    if (c * 2 >= b - a) out.add(k)
  })
  by.set(bleeped, out)
  return out
}

function analyse(cue: Cue, words: Word[], bleepedSet: Set<number>, orphans?: number[]) {
  const bleeped = withCovered(words, bleepedSet)
  const tokens = tokensOf(cue.text)
  const masked = new Set<number>()
  const wi = cueWi(cue)
  const mine = wi.filter((k) => bleeped.has(k) && words[k])
  const orph = (orphans ?? []).filter((k) => words[k] && !wi.includes(k) && words[k].start >= cue.start - 0.01 && words[k].start < cue.end + 0.01)
  // A bleeped word that no subtitle holds, said in none of this one's words and outside its time: a token it was typed as (one that goes with none of its words) is hidden too.
  const far = (orphans ?? []).filter((k) => words[k] && !wi.includes(k) && !orph.includes(k))
  // A subtitle with no word of its own (made by hand, or imported): any bleeped word of the video may have been typed into it, in time or not.
  const any = wi.some((k) => words[k]) ? [] : [...bleeped].filter((k) => words[k]).sort((a, b) => a - b)
  // Every bleeped word of the video, typed into any subtitle: a token that says one is hidden, unless it goes strongly with its own unbleeped word of that text.
  const allKeys = new Set([...bleeped].filter((k) => words[k]).map((k) => keyOf(words[k].text)))
  const allNorm = [...bleeped].filter((k) => words[k]).map((k) => normWord(words[k].text)).filter(Boolean)
  const typed = allKeys.size > 0 && tokens.some((x) => hit(x.t, allKeys) || allNorm.some((w) => looksLike(x.t, w)))
  if (mine.length === 0 && orph.length === 0 && far.length === 0 && any.length === 0 && !typed) return { tokens, masked, warn: false }
  // The texts said in the recording and not bleeped: a token that is one of them is a word heard as is, not a respelling to warn for.
  let heardSet: Set<string> | null = null
  const heard = (t: string) => {
    if (!heardSet) heardSet = new Set(words.filter((_, k) => !bleeped.has(k)).map((x) => normWord(x.text)))
    return heardSet.has(normWord(t))
  }
  let warn = false
  if (mine.length > 0) {
    const al = alignCue(tokens.map((x) => x.t), wi, words)
    if (al.exact) {
      // The text as the words were said (one token for each word): masked by place, as the app does.
      wi.forEach((k, p) => { if (bleeped.has(k)) masked.add(p) })
    } else {
      const keys = new Set(mine.map((k) => keyOf(words[k].text)))
      tokens.forEach((x, p) => { if (hit(x.t, keys)) masked.add(p) })
      // The same count, every token with a word and only bleeped words respelled in place: they are as good as said (as before).
      // (Only when each one's text is near the word's: an unrelated word in a bleeped word's place is not as good as said.)
      const inPlace = tokens.length === wi.length && al.tok.every((q, i) => q === i) && [...al.weak].every((q) => bleeped.has(wi[q]))
      wi.forEach((k, q) => {
        if (!bleeped.has(k) || !words[k]) return
        if (al.word[q] >= 0) {
          masked.add(al.word[q])
          if (al.weak.has(q) && !inPlace) warn = true
          // Aligned by a prefix form while a word of the subtitle has no token: that token may be the other word's, and this word's lost.
          if (al.form.has(q) && al.word.some((p) => p < 0)) warn = true
        } else {
          // Taken out, or respelled beyond telling: said, and a token nobody has that looks like it is hidden.
          warn = true
          const w = normWord(words[k].text)
          tokens.forEach((x, p) => { if (al.tok[p] < 0 && looksLike(x.t, w)) masked.add(p) })
        }
      })
      // The count changed and a bleeped word's text is in fewer tokens than the words that said it (as develop's rule).
      if (tokens.length !== wi.length) {
        for (const key of keys) {
          const said = [...wi, ...orph].filter((k) => words[k] && keyOf(words[k].text) === key).length
          const found = tokens.filter((x) => hit(x.t, new Set([key]))).length
          if (found < said) warn = true
        }
      }
      // A token joined with a hyphen or a maqaf that holds a part no word of the subtitle says and that looks like a bleeped word: it may be that word, respelled.
      const bn2 = mine.map((k) => normWord(words[k].text)).filter(Boolean)
      const said = new Set(wi.filter((k) => words[k]).flatMap((k) => forms(normWord(words[k].text))))
      tokens.forEach((x) => {
        const parts = normWord(x.t).split(/[-־]+/).map(normWord).filter(Boolean)
        if (parts.length > 1 && parts.some((p) => !forms(p).some((f) => said.has(f)) && !said.has(p) && bn2.some((w) => looksLike(p, w)))) warn = true
      })
      // A token that looks like a bleeped word but is not hidden (it goes with another word, or is new): it may be that word, moved.
      const bn = mine.map((k) => normWord(words[k].text)).filter(Boolean)
      tokens.forEach((x, p) => { if (!masked.has(p) && !(al.tok[p] >= 0 && !al.weak.has(al.tok[p])) && bn.some((w) => looksLike(x.t, w))) warn = true })
    }
  }
  if (far.length > 0) {
    const keys = new Set(far.map((k) => keyOf(words[k].text)))
    const al = wi.length > 0 ? alignCue(tokens.map((x) => x.t), wi, words) : null
    tokens.forEach((x, p) => { if ((!al || al.tok[p] < 0 || al.weak.has(al.tok[p])) && hit(x.t, keys)) masked.add(p) })
    // A token that goes with none of the subtitle's words and looks like one of them, but is not hidden: that word, deleted and typed again with another spelling.
    const fn = far.map((k) => normWord(words[k].text)).filter(Boolean)
    tokens.forEach((x, p) => { if (!masked.has(p) && (!al || al.tok[p] < 0 || al.weak.has(al.tok[p])) && !heard(x.t) && fn.some((w) => looksLike(x.t, w))) warn = true })
  }
  if (any.length > 0) {
    // Every token that says a bleeped word is hidden; one that only looks like one of them warns.
    const keys = new Set(any.map((k) => keyOf(words[k].text)))
    tokens.forEach((x, p) => { if (hit(x.t, keys)) masked.add(p) })
    const bn = any.map((k) => normWord(words[k].text)).filter(Boolean)
    tokens.forEach((x, p) => { if (!masked.has(p) && !heard(x.t) && bn.some((w) => looksLike(x.t, w))) warn = true })
  }
  if (orph.length > 0) {
    const keys = new Set(orph.map((k) => keyOf(words[k].text)))
    tokens.forEach((x, p) => { if (hit(x.t, keys)) masked.add(p) })
    const noHit = (k: number) => !tokens.some((x) => hit(x.t, new Set([keyOf(words[k].text)])))
    if (orph.some(noHit)) warn = true
  }
  if (typed && any.length === 0) {
    const al = wi.some((k) => words[k]) ? alignCue(tokens.map((x) => x.t), wi, words) : null
    tokens.forEach((x, p) => { if (hit(x.t, allKeys) && !(al && al.tok[p] >= 0 && !al.weak.has(al.tok[p]) && !bleeped.has(wi[al.tok[p]]))) masked.add(p) })
    // One that only looks like a bleeped word (typed with another spelling in a subtitle that does not say it) and is not a word heard as is: it warns.
    tokens.forEach((x, p) => { if (!masked.has(p) && (!al || al.tok[p] < 0 || al.weak.has(al.tok[p])) && !heard(x.t) && allNorm.some((w) => looksLike(x.t, w))) warn = true })
  }
  if (tokens.length === 0) warn = false
  return { tokens, masked, warn }
}

/**
 * The cue's text with its bleeped words as ****, the punctuation around them kept (always 4 stars, as the app, so the
 * length doesn't hint at the word). By the subtitle's own words (see [Cue.wi]); once its text was edited, also every token
 * that says what one of them said, and its words by place when they still fit the text one to one.
 */
export function maskCue(cue: Cue, words: Word[], bleeped: Set<number>, orphans?: number[]): string {
  if (bleeped.size === 0) return cue.text
  const { masked } = analyse(cue, words, bleeped, orphans)
  if (masked.size === 0) return cue.text
  let p = -1
  return cue.text.replace(/\S+/g, (tok) => {
    if (!masked.has(++p)) return tok
    const m = /^([^\p{L}\p{N}\p{M}]*)[\s\S]*?([^\p{L}\p{N}\p{M}]*)$/u.exec(tok)
    // (A token with no letters is hidden whole.)
    return /[\p{L}\p{N}]/u.test(tok) ? (m?.[1] ?? '') + '****' + (m?.[2] ?? '') : '****'
  })
}

/** Whether a bleeped word of [cue] is in none of its tokens and the text no longer fits its words: the subtitle may show it. */
export const maskWarning = (cue: Cue, words: Word[], bleeped: Set<number>, orphans?: number[]) => bleeped.size > 0 && analyse(cue, words, bleeped, orphans).warn

/** Whether [cue] holds a bleeped word. */
export const hasBleeped = (cue: Cue, bleeped: Set<number>) => bleeped.size > 0 && cueWi(cue).some((k) => bleeped.has(k))

/**
 * Which part (0 until bounds.length - 1) each word of [wi] goes to when the text is cut at the token [bounds] (0, ..., token count):
 * the part that holds the token the word is aligned to (see [alignCue], so a text with its words moved still gives each word to
 * the part with its token), a word only near-respelled to the part with that token, and a word with no token to the part of the
 * next token with its text (the one before, when none). The app's `Align.splitWi`.
 */
export function splitWi(tokens: { t: string; i: number }[], wi: number[], words: Word[], bounds: number[]): number[][] {
  const k = bounds.length - 1
  const out: number[][] = Array.from({ length: k }, () => [])
  const partOf = (i: number) => { let p = 0; while (p + 1 < k && bounds[p + 1] <= i) p++; return p }
  const al = wi.length > 0 && wi.every((j) => words[j]) ? alignCue(tokens.map((x) => x.t), wi, words, true) : null
  let cursor = 0, side = 0
  wi.forEach((j, q) => {
    const at = al ? (al.word[q] >= 0 ? al.word[q] : (al.near.get(q) ?? -1)) : -1
    if (at >= 0) { side = partOf(at); cursor = at + 1 }
    else if (!al && tokens.length === wi.length) side = partOf(q)
    else {
      const key = words[j] ? keyOf(words[j].text) : null
      let i = cursor
      while (key !== null && i < tokens.length && keyOf(tokens[i].t) !== key) i++
      if (key !== null && i < tokens.length) { cursor = i + 1; side = partOf(i) }
    }
    out[side].push(j)
  })
  return out
}

/**
 * [cue] in two at character [at] of its text (moved to the nearest gap between words): the words go to the half that has
 * their text (the first [n] words, while the text is the words said). Null when it can't be split (a cue under 0.4 s, one
 * word), or when what a half masks is less than the whole did (given [bleeped]).
 */
export function splitCue(cue: Cue, at: number, words: Word[], bleeped?: Set<number>, orphans?: number[]): [Cue, Cue] | null {
  const tokens = tokensOf(cue.text)
  if (tokens.length < 2) return null
  // A cue too short to hold two (0.2 s each) is not split.
  if (cue.end - cue.start < 0.4 - 1e-6) return null
  let n1 = tokens.filter((x) => x.i < at).length
  const last = tokens[n1 - 1]
  if (last && at < last.i + last.t.length && at - last.i <= last.t.length / 2) n1--
  if (n1 <= 0 || n1 >= tokens.length) return null
  const textA = cue.text.slice(0, tokens[n1].i).trim(), textB = cue.text.slice(tokens[n1].i).trim()
  const wi = cueWi(cue)
  const [w1, w2] = splitWi(tokens, wi, words, [0, n1, tokens.length])
  const len = cue.end - cue.start
  const next = w2.map((k) => words[k]?.start).find((x) => x !== undefined && x > cue.start && x < cue.end)
  let t = next ?? cue.start + len * (textA.length / (textA.length + textB.length))
  t = Math.min(cue.end - 0.2, Math.max(cue.start + 0.2, t))
  const first: Cue = { ...cue, end: t, text: textA, tr: undefined, trm: undefined, wi: w1 }
  const second: Cue = { ...cue, id: newCueId(), start: t, text: textB, tr: undefined, trm: undefined, wi: w2, speaker: cue.speaker }
  if (bleeped && bleeped.size > 0) {
    const was = analyse(cue, words, bleeped, orphans)
    const a = analyse(first, words, bleeped, orphans), b = analyse(second, words, bleeped, orphans)
    // A subtitle that may already show a bleeped word is fixed first: its halves could not tell which word went where.
    if (was.warn || a.warn || b.warn) return null
    for (const p of was.masked) if (!(p < n1 ? a.masked.has(p) : b.masked.has(p - n1))) return null
  }
  return [first, second]
}

/** [cue] split at the playhead [time]: before the first word that starts at or after it (as the app's split at the word nearest to the playhead). */
export function splitCueAtTime(cue: Cue, time: number, words: Word[], bleeped?: Set<number>, orphans?: number[]): [Cue, Cue] | null {
  const tokens = tokensOf(cue.text)
  if (tokens.length < 2) return null
  const wi = cueWi(cue)
  let k: number
  // With the text not the words said: by the playhead's place in the time.
  if (wi.length === tokens.length && wi.every((j) => words[j])) k = wi.filter((j) => words[j].start < time - 0.02).length
  else k = Math.round(tokens.length * Math.min(1, Math.max(0, (time - cue.start) / Math.max(0.001, cue.end - cue.start))))
  k = Math.min(tokens.length - 1, Math.max(1, k))
  return splitCue(cue, tokens[k].i, words, bleeped, orphans)
}

/** The letters and digits of [text] (by code point; a mark such as niqqud is none), at least 1: the app's WordTimes.letters. */
const letterCount = (text: string) => Math.max(1, Array.from(text).filter((c) => /[\p{L}\p{Nd}]/u.test(c)).length)

/** One pass over start/end times in ms (see [repairWordTimes]); returns whether anything changed. */
function repairPass(s: number[], e: number[], l: number[], back: boolean): boolean {
  const n = s.length
  const short = (i: number) => e[i] - s[i] < Math.max(WORD_SHORT_FLOOR_MS, WORD_SHORT_MS_PER_LETTER * l[i])
  let changed = false
  for (let i = 0; i < n;) {
    if (!short(i)) { i++; continue }
    let j = i
    while (j + 1 < n && short(j + 1)) j++
    // The word before is long for its letters and ends where these start (or after): it took their time, so they share it backward too.
    const p = back && i > 0 && e[i - 1] - s[i - 1] > WORD_LONG_MS_PER_LETTER * l[i - 1] && s[i] - e[i - 1] <= WORD_JOIN_GAP_MS ? i - 1 : i
    const a = s[p]
    let b = e[i], lt = 0
    for (let m = p; m <= j; m++) { b = Math.max(b, e[m]); lt += l[m] }
    let k = j
    if (b - a < WORD_NEED_MS_PER_LETTER * lt && k + 1 < n && s[k + 1] - b <= WORD_JOIN_GAP_MS) { k++; b = Math.max(b, e[k]); lt += l[k] }
    if (b - a < WORD_NEED_MS_PER_LETTER * lt) b = Math.max(b, Math.min(a + WORD_NEED_MS_PER_LETTER * lt, k + 1 < n ? s[k + 1] : Infinity))
    let c = 0, from = a
    for (let m = p; m <= k; m++) {
      c += l[m]
      const to = a + Math.floor(((b - a) * c) / lt)
      if (s[m] !== from || e[m] !== to) changed = true
      s[m] = from; e[m] = to
      from = to
    }
    i = k + 1
  }
  return changed
}

/**
 * Word times with the collapsed ones mended (the app's WordTimes.repair; vectors: shared/vectors/words/repair.json). The recognizer
 * sometimes gives a word no length (start = end) and the next word the time of both, so a bleep over the first would be empty and the
 * speech would stay in the video. A word shorter than WORD_SHORT_MS_PER_LETTER per letter (and WORD_SHORT_FLOOR_MS) is collapsed; a
 * run of them and the word after (when it starts within WORD_JOIN_GAP_MS and the run has less than WORD_NEED_MS_PER_LETTER per
 * letter) share their time by letters; so does a word before them that is longer than WORD_LONG_MS_PER_LETTER per letter (it took their
 * time). With no word after, the run's end is pushed out to what it needs, but not into the next word.
 * The passes repeat until nothing changes (a mended word can still be short for its letters), so a mended list is mended as it is.
 * [words] in time order; same length and order; words that are fine are the same objects; a word that moved keeps what it was in
 * [Word.rs]/[Word.re] (the recognizer's times), which [wordSpan] and [bleepRanges] still cover.
 *
 * Limit: a word that is short but not under the threshold (30 ms a letter) is not touched, so a bleep over it has only the pad
 * (BLEEP_PAD_S) to make up for times that are a little off.
 */
export function repairWordTimes(words: Word[], back = true): Word[] {
  const l = words.map((w) => letterCount(w.text))
  const run = (allowBack: boolean) => {
    const s = words.map((w) => Math.round(w.start * 1000)), e = words.map((w) => Math.round(w.end * 1000))
    for (let pass = 0; pass < 32 && repairPass(s, e, l, allowBack); pass++);
    return { s, e }
  }
  const m = run(back), f = back ? run(false) : m
  return words.map((w, i) => {
    const s0 = Math.round(w.start * 1000), e0 = Math.round(w.end * 1000)
    if (m.s[i] === s0 && m.e[i] === e0 && f.s[i] === s0 && f.e[i] === e0) return w
    return { ...w, start: m.s[i] / 1000, end: m.e[i] / 1000, rs: w.rs ?? w.start, re: w.re ?? w.end, fs: Math.min(w.fs ?? f.s[i] / 1000, f.s[i] / 1000), fe: Math.max(w.fe ?? f.e[i] / 1000, f.e[i] / 1000) }
  })
}

/** A word's stretch for a bleep: its (mended) time, the time the recognizer gave it and the time it gets from the word after it alone, whichever reaches further each way: when in doubt the bleep covers more. */
export const bleepSpan = (w: Word): { start: number; end: number } => {
  const start = Math.min(w.start, w.rs ?? w.start, w.fs ?? w.start)
  return { start, end: Math.max(w.end, w.re ?? w.end, w.fe ?? w.end, start + 0.08) }
}

/**
 * Not used by the web app yet (pending measurement of transformers.js word times). The span (ms, before the bleep's pad) a bleep covers over a word, from token-level DTW times: [first] of its first letter, [last] of
 * its last letter, [comma] of the comma that ends it (-1: none), [nextFirst] of the next word's first letter (null: no next word).
 * The app's DtwSpan.spans; vectors: shared/vectors/words/dtw.json. The first letter is aligned late (so the start goes back by
 * DTW_LEAD_MS), the last letter about right, a comma at the end of the word; the end is kept DTW_NEXT_GAP_MS off the next word.
 */
export function dtwSpanMs(first: number, last: number, comma: number, nextFirst: number | null): [number, number] {
  const start = Math.max(0, first - DTW_LEAD_MS)
  let end = Math.max(last + DTW_TAIL_MS, comma)
  if (nextFirst !== null) end = Math.min(end, Math.max(nextFirst - DTW_NEXT_GAP_MS, last + DTW_MIN_TAIL_MS))
  return [start, Math.max(end, start + 1)]
}

/** The time stretches of the bleeped words (collapsed word times mended first, see [repairWordTimes]; see [bleepSpan]). */
export function bleepRanges(words: Word[], bleeped: Set<number>) {
  if (bleeped.size === 0) return []
  const w = repairWordTimes(words)
  return [...bleeped].sort((a, b) => a - b).map((k) => bleepSpan(w[k]))
}
