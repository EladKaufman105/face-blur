import type { CutMap } from './cutmap'
import { CUE_BACK_MAX_MS, CUE_END_DROP_DB, CUE_FORWARD_MAX_MS, CUE_JOIN_GAP_MS, CUE_LAST_MIN_MS, CUE_LEAD_MS, CUE_MIN_PIECE_MS, CUE_MIN_SHOW_MS, CUE_MIN_WORD_MS, CUE_ORPHAN_REACH_MS, CUE_ORPHAN_LEAD_MS, CUE_SAID_MIN_MS, CUE_NO_SOUND_TAIL_MS, CUE_PAUSE_STEPS, CUE_STEP_APART_MS, CUE_TAIL_MAX_MS, CUE_TRIM_MS, CUE_UNSURE_LEAD_MS } from '../gen/cues.ts'
import type { Envelope } from './silence'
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
   * The text the translator made its translation from (the masked text, as the video showed it). Only the translator
   * writes it (and [mergeCues] of two such); typing in the translation takes it away (see [typedTr]). In a video with
   * a bleep the translation shows only while this is what the subtitle shows (see [trVisible]).
   */
  trs?: string
  /**
   * The source as projects saved before [trs] kept it. Hand edits left it standing, so it is not believed once the
   * video has a bleep; with none, it still tells a translation of an older text.
   */
  trm?: string
  /** The person checked this translation and approved showing it, for the state [approvalStamp] describes. */
  ok?: string
  /** A change of the bleeps left the translation waiting to be made again (see retranslate.ts). */
  pend?: 'translate'
  /** What the translation was before changes of the bleeps, by the masked text it showed for: an un-bleep brings it back. */
  kept?: KeptTr[]
}
export type KeptTr = { src: string; tr: string; trs?: string; trm?: string; ok?: string }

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
 * [a] and the cue after it as one: the text and the words of both. The joined translation says what it was made from
 * only if the translator made every translated piece of it ([Cue.trs]; a piece without a translation gives its text);
 * otherwise it has no source, and a bleep hides it (see [trVisible]).
 */
export function mergeCues(a: Cue, b: Cue): Cue {
  const tr = a.tr || b.tr ? [a.tr ?? '', b.tr ?? ''].join(' ').trim() : undefined
  const merged: Cue = { ...a, end: b.end, text: (a.text + ' ' + b.text).trim(), tr, wi: [...new Set([...cueWi(a), ...cueWi(b)])] }
  const made = (c: Cue) => (c.tr ? c.trs : c.text)
  const ma = made(a), mb = made(b)
  delete merged.trm
  delete merged.ok
  // A translation on its way stays on its way: it is made again of the joined text.
  if ((a.pend || b.pend) && tr) merged.pend = 'translate'
  else delete merged.pend
  delete merged.kept
  if (tr !== undefined && ma !== undefined && mb !== undefined) merged.trs = [ma, mb].join(' ').trim()
  else delete merged.trs
  return merged
}

export type { SubShow, SubStyle } from './substyle'
export { DEFAULT_SUB_STYLE } from './substyle'
import type { SubShow } from './substyle'

export const LANGUAGES: [string | null, string][] = [[null, 'אוטומטי'], ['hebrew', 'עברית'], ['arabic', 'ערבית'], ['english', 'אנגלית'], ['russian', 'רוסית']]

const PAUSE = 0.7
const MAX_CHARS = 64

// ---------------------------------------------------------------- CUE TIMES (the app's `CueHold` in edit/CueHold.kt)
//
// A subtitle made from recognized words appears a little before the speech starts and leaves a little before it ends. Where the speech
// starts and ends comes from the sound ([Envelope]); the recognizer's word times are wrong both ways and only say where to look.
// Display only: a bleep is made from the words' own times (`bleepSpan`), never from a cue's start or end. All times here are whole ms.

const STEP_MS = 20

/** Whether step [i] has speech in it: loud, or a quiet run too short to be a pause between loud steps (a stop consonant). */
function voiced(db: Float32Array, thr: number, i: number): boolean {
  if (i < 0 || i >= db.length) return false
  if (db[i] >= thr) return true
  let a = i, b = i
  while (a > 0 && db[a - 1] < thr && i - a < CUE_PAUSE_STEPS) a--
  while (b < db.length - 1 && db[b + 1] < thr && b - i < CUE_PAUSE_STEPS) b++
  return b - a + 1 < CUE_PAUSE_STEPS && a > 0 && b < db.length - 1 && db[a - 1] >= thr && db[b + 1] >= thr
}

/**
 * When the speech of a word given at [start]..[end] really starts. Speech at [start]: back to the last pause, at most
 * CUE_BACK_MAX_MS and not past [notBefore] (the words before ended there) unless the pause is found right there. Silence at [start]:
 * forward to the first speech, at most CUE_FORWARD_MAX_MS and before [end]. The sound can't tell (no pause, nothing, or no sound):
 * CUE_UNSURE_LEAD_MS before [start].
 */
export function speechOnset(env: Envelope | undefined, start: number, end: number, notBefore: number): number {
  const unsure = start - CUE_UNSURE_LEAD_MS
  if (!env) return unsure
  const { db, thr } = env
  const k = Math.floor(start / STEP_MS)
  if (voiced(db, thr, k)) {
    const low = Math.max(notBefore, start - CUE_BACK_MAX_MS, 0)
    let j = k
    while (j > 0 && j * STEP_MS > low && voiced(db, thr, j - 1)) j--
    return j > 0 && !voiced(db, thr, j - 1) ? j * STEP_MS : unsure
  }
  const limit = Math.min(end, start + CUE_FORWARD_MAX_MS)
  for (let j = k + 1; j * STEP_MS < limit; j++) if (voiced(db, thr, j) && voiced(db, thr, j + 1)) return j * STEP_MS
  return unsure
}

/**
 * When the speech of the last word ([lastStart]..[lastEnd]) really ends; [nextOnset]: where the next subtitle's speech starts.
 * Speech at [lastEnd]: on to the next pause, at most CUE_TAIL_MAX_MS; no pause before the next speech: that is where it ends. Silence:
 * back to the last speech, at most CUE_BACK_MAX_MS and after [lastStart]. The sound can't tell: [lastEnd].
 */
export function speechEnd(env: Envelope | undefined, lastStart: number, lastEnd: number, nextOnset?: number): number {
  if (!env) return lastEnd + CUE_NO_SOUND_TAIL_MS
  const { db } = env
  const thr = env.thr - CUE_END_DROP_DB
  if (nextOnset !== undefined) {
    // A pause right before the next speech that began before the recognizer's end: the end is late, the speech stopped there.
    let p = Math.floor(nextOnset / STEP_MS) - 1
    if (p >= 0 && !voiced(db, thr, p)) {
      while (p > 0 && p * STEP_MS > lastStart && !voiced(db, thr, p - 1)) p--
      if (p * STEP_MS > lastStart && p * STEP_MS < lastEnd && voiced(db, thr, p - 1)) return p * STEP_MS
    }
  }
  const k = Math.floor(Math.max(0, lastEnd - 1) / STEP_MS)
  if (voiced(db, thr, k)) {
    const limit = Math.min(lastEnd + CUE_TAIL_MAX_MS, nextOnset ?? Infinity)
    let j = k + 1
    while (j * STEP_MS < limit && voiced(db, thr, j)) j++
    if (!voiced(db, thr, j)) return j * STEP_MS
    // Speech all the way to the next subtitle's: one runs into the other.
    return nextOnset !== undefined && j * STEP_MS >= nextOnset ? nextOnset + CUE_TRIM_MS : lastEnd
  }
  const low = Math.max(lastStart + CUE_MIN_WORD_MS, lastEnd - CUE_BACK_MAX_MS)
  for (let j = k - 1; j >= 1 && (j + 1) * STEP_MS > low; j--) if (voiced(db, thr, j) && voiced(db, thr, j - 1)) return (j + 1) * STEP_MS
  return lastEnd
}

/** When a subtitle whose speech starts at [onset] appears; after the one that appeared at [prevStart], whose word started [wordGap] ms before its own. */
export function cueAppears(onset: number, prevStart?: number, wordGap = 0): number {
  const s = Math.max(0, onset - CUE_LEAD_MS)
  return prevStart === undefined ? s : Math.max(s, prevStart + Math.max(CUE_MIN_PIECE_MS, Math.min(CUE_STEP_APART_MS, wordGap)))
}

/**
 * When a subtitle that appeared at [start] and whose speech ends at [end] leaves; [nextStart]: when the next one appears (none: the
 * last). The cap comes last: it never passes the next one (cues are half-open, so touching ones do not overlap).
 */
export function cueLeaves(start: number, end: number, nextStart?: number): number {
  const e = Math.max(end - CUE_TRIM_MS, start + CUE_MIN_SHOW_MS)
  if (nextStart === undefined) return Math.max(e, start + CUE_LAST_MIN_MS)
  return Math.max(nextStart - e <= CUE_JOIN_GAP_MS ? nextStart : Math.min(e, nextStart), start)
}

/** What one subtitle's times are made from: its first word, its last word's start and the latest end of its words. */
export interface CueWords { start: number; firstEnd: number; lastStart: number; end: number }

/** The [start, end] of subtitles in order, made from their words and, when it is there, the sound ([env]); [duration]: of the sound, 0 unknown. */
export function cueTimes(groups: CueWords[], env?: Envelope, duration = 0): [number, number][] {
  let before = 0
  const onsets = groups.map((g, i) => {
    const on = speechOnset(env, g.start, Math.min(g.firstEnd, groups[i + 1]?.start ?? Infinity), before)
    before = Math.max(before, g.end)
    return on
  })
  const starts: number[] = []
  groups.forEach((g, i) => starts.push(cueAppears(onsets[i], starts[i - 1], i > 0 ? g.start - groups[i - 1].start : 0)))
  return groups.map((g, i) => {
    const next = starts[i + 1]
    let end = cueLeaves(starts[i], speechEnd(env, g.lastStart, g.end, onsets[i + 1]), next)
    // The last one never outlasts the sound.
    if (next === undefined && duration > 0) end = Math.min(end, Math.max(duration, starts[i] + CUE_LAST_MIN_MS))
    return [starts[i], end]
  })
}

/**
 * A sentence cut into pieces (words per subtitle), as the app's `CueHold.pieces`: [start, end] is the sentence's time, [nextStart] when the
 * next sentence appears (none: the last), [soundEnd] the sound's length (0 unknown). The first piece appears with the sentence, each later
 * one just before its speech and before the next sentence; the last one stays as the sentence did, and at least 0.8 s where there is room.
 */
export function pieceTimes(start: number, end: number, parts: CueWords[], env?: Envelope, nextStart?: number, soundEnd = 0): [number, number][] {
  const k = parts.length
  if (k <= 1) return [[start, end]]
  const next = nextStart !== undefined && nextStart > start ? nextStart : undefined
  const bound = next ?? (soundEnd > 0 ? Math.max(soundEnd, end) : undefined)
  const step = bound === undefined ? CUE_MIN_PIECE_MS : Math.min(CUE_MIN_PIECE_MS, Math.floor((bound - start) / k))
  const onsets: number[] = [start], starts: number[] = [start]
  let before = parts[0].end
  for (let j = 1; j < k; j++) {
    const p = parts[j]
    onsets[j] = speechOnset(env, p.start, Math.min(p.firstEnd, parts[j + 1]?.start ?? Infinity), before)
    before = Math.max(before, p.end)
    let s = cueAppears(onsets[j], starts[j - 1], p.start - parts[j - 1].start)
    if (bound !== undefined) s = Math.min(s, bound - (k - j) * step)
    starts[j] = Math.max(s, starts[j - 1] + step)
  }
  return parts.map((p, j) => {
    const s = starts[j]
    if (j < k - 1) return [s, cueLeaves(s, speechEnd(env, p.lastStart, p.end, onsets[j + 1]), starts[j + 1])]
    if (next !== undefined) return [s, cueLeaves(s, end + CUE_TRIM_MS, next)]
    // The last one never outlasts the sound.
    return [s, Math.max(end, Math.min(s + CUE_MIN_SHOW_MS, soundEnd > 0 ? Math.max(soundEnd, s + CUE_LAST_MIN_MS) : Infinity))]
  })
}

let nextCue = 1

export function isNoise(t: string) {
  const s = t.trim()
  return !s || (s.startsWith('[') && s.endsWith(']')) || (s.startsWith('(') && s.endsWith(')')) || !/[\p{L}\p{N}]/u.test(s)
}

/**
 * How many of the last words of [before] go with [lone], a word cut off alone: up to a comma among the last three, else one. 0 when
 * [before] would be left with less than two. The same in the app's SubtitleEngine.takeAlong.
 */
export function takeAlong(before: string[], lone: string): number {
  const most = Math.min(3, before.length - 2)
  if (most < 1) return 0
  for (let n = 1; n <= most; n++) {
    const len = before.slice(-n).reduce((a, w) => a + w.length + 1, 0) + lone.length
    if (/[,،;؛:]$/.test(before[before.length - n - 1]) && len <= MAX_CHARS) return n
  }
  return 1
}

/**
 * Words -> cues, as the Android app makes them: a new one after . ? ! or a pause, or when it
 * would grow past 64 characters ([maxWords]: also after that many words, evenly). At least 0.8 s
 * on screen, no overlaps.
 */
export function wordsToCues(words: Word[], maxWords = 0, maxChars = 0, duration = 0, env?: Envelope): Cue[] {
  // Each word with its place in [words]: a subtitle keeps these.
  const sorted = words.map((w, i) => ({ w, i })).filter((x) => !isNoise(x.w.text)).sort((a, b) => a.w.start - b.w.start)
  const groups: { w: Word; i: number }[][] = []
  // The groups cut only for their length, in the middle of what is said.
  const midway: number[] = []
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
      if (full && !end && !pause) midway.push(groups.length)
      groups.push(cur)
      cur = []
      chars = 0
    }
  })
  // One word left alone after such a cut takes the end of the group before it along.
  for (const i of midway) {
    if (groups[i + 1]?.length !== 1) continue
    const n = takeAlong(groups[i].map((x) => x.w.text.trim()), groups[i + 1][0].w.text.trim())
    if (n > 0) groups[i + 1].unshift(...groups[i].splice(-n))
  }
  // The sentences are timed first, then each is cut into its pieces (as the app: sentences(), then Subtitles.split).
  type Group = typeof groups[number]
  const cut = (g: Group): Group[] => {
    const out: Group[] = []
    if (maxWords > 0) {
      // Nearly equal parts of at most [maxWords].
      const size = Math.ceil(g.length / Math.ceil(g.length / maxWords))
      for (let i = 0; i < g.length; i += size) out.push(g.slice(i, i + size))
    } else if (maxChars > 0) {
      // Cut before the word that would pass [maxChars] (as the app's split by characters).
      let part: Group = []
      let len = 0
      for (const x of g) {
        const n = x.w.text.trim().length
        const add = len === 0 ? n : len + 1 + n
        if (len > 0 && add > maxChars) { out.push(part); part = [x]; len = n }
        else { part.push(x); len = add }
      }
      if (part.length) out.push(part)
    } else out.push(g)
    return out
  }
  const ms = (s: number) => Math.round(s * 1000)
  const wordsOfCue = (g: Group): CueWords => ({ start: ms(g[0].w.start), firstEnd: ms(g[0].w.end), lastStart: ms(g[g.length - 1].w.start), end: Math.max(...g.map((x) => ms(x.w.end))) })
  const times = cueTimes(groups.map(wordsOfCue), env, ms(duration))
  return groups.flatMap((g, i) => {
    const parts = cut(g)
    const at = pieceTimes(times[i][0], times[i][1], parts.map(wordsOfCue), env, times[i + 1]?.[0], ms(duration))
    return parts.map((p, j) => ({ id: nextCue++, start: at[j][0] / 1000, end: at[j][1] / 1000, text: p.map((x) => x.w.text.trim()).join(' '), wi: p.map((x) => x.i) }))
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
  const as = (c: Cue, text: string): Cue => (text === c.text ? c : { ...c, text, trm: c.tr ? (c.trs ?? c.trm ?? c.text) : c.trm })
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
    out.push({ ...c, text, tr: undefined, trs: undefined, trm: undefined, wi })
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
export function shownText(c: Cue, text: string, show: SubShow | undefined, maskOn: boolean, bleeped: boolean, ok = false): string {
  const tr = c.tr?.trim()
  if (!tr || !show || show === 'src') return text
  if (maskOn && !trVisible(c, text, bleeped, ok)) return text
  return show === 'tr' ? tr : text + '\n' + tr
}

/**
 * Whether [c]'s translation may show next to [masked] (what the subtitle shows now). With no bleeped word in the video
 * ([bleeped] false) any translation does, as in the app. With one, only a translation the translator made from exactly
 * that text ([Cue.trs]), or one the person checked and approved as it is ([ok]: see [approved]): any other may say the word.
 */
export const trVisible = (c: Cue, masked: string, bleeped: boolean, ok = false) => !c.tr || (!bleeped && !staleStars(c, masked)) || c.trs === masked || ok

/** Stars of a bleep that is gone: a translation made from a masked text (or waiting to be made again) that still has them. It does not show. */
const staleStars = (c: Cue, masked: string) => !!c.tr?.includes('*') && (!!c.trs?.includes('****') || c.pend === 'translate') && !masked.includes('****')

/** What typing [tr] as a subtitle's translation changes: it is no longer the translator's, nor approved. */
export const typedTr = (tr: string): Partial<Cue> => ({ tr, trs: undefined, trm: undefined, ok: undefined, pend: undefined })

/**
 * The bleeped words of the whole video as an approval records them: every word a bleep covers (a neighbour's included), and what
 * any subtitle hides as one (so a bleeped word whose text was edited counts as a word of its own). Null: a bleeped word's text
 * isn't known, and nothing can be approved.
 */
function bleepedKeys(cues: Cue[], words: Word[], bleeped: Set<number>, orphans?: Orphans): string[] | null {
  let by = bleepedKeysMemo.get(cues)
  if (by && by.words === words && by.bleeped === bleeped && by.orphans === orphans) return by.keys
  const all = [...withCovered(words, bleeped)]
  let keys: string[] | null = null
  if (all.every((k) => !!words[k]?.text.trim())) {
    const out = new Set(all.map((k) => keyOf(words[k].text)))
    if (all.length) {
      for (const c of cues) {
        const { tokens, masked } = analyse(c, words, bleeped, orphans)
        for (const i of masked) out.add(keyOf(tokens[i].t))
      }
    }
    keys = [...out].sort()
  }
  bleepedKeysMemo.set(cues, (by = { words, bleeped, orphans, keys }))
  return keys
}
const bleepedKeysMemo = new WeakMap<Cue[], { words: Word[]; bleeped: Set<number>; orphans: Orphans | undefined; keys: string[] | null }>()

/** What an approval holds only for exactly: the masked text, the subtitle's text, its translation, and what is bleeped in it. */
function approvalOwn(c: Cue, words: Word[], bleeped: Set<number>, orphans?: Orphans): unknown[] {
  const own = new Set(cueWi(c))
  const ids = [...bleeped].filter((k) => own.has(k) || (!!words[k] && words[k].start < c.end && words[k].end > c.start)).sort((a, b) => a - b)
  return [maskCue(c, words, bleeped, orphans), c.text, c.tr ?? '', ids]
}

/**
 * What an approval of [c]'s translation is given for: what is its own ([approvalOwn]) and the bleeped words of the whole video
 * ([bleepedKeys], of all the subtitles [cues]). '' when there is nothing it can be given for.
 */
export function approvalStamp(c: Cue, words: Word[], bleeped: Set<number>, orphans: Orphans | undefined, cues: Cue[]): string {
  const keys = bleepedKeys(cues, words, bleeped, orphans)
  return keys ? JSON.stringify([...approvalOwn(c, words, bleeped, orphans), keys]) : ''
}

/** The numbers of [text], Arabic-Indic and Persian digits as 0 to 9, without what keeps their digits apart (as the app's Align). */
const NUMBER = /[0-9](?:[\t\n\v\f\r \u00a0\u1680\u2000-\u200f\u2028\u2029\u202f\u205f\u2060\u3000\ufeff\-.()\/\u05be\u2010-\u2015]*[0-9])*/g
const numbersOf = (text: string) => (text.replace(/[\u0660-\u0669\u06f0-\u06f9]/g, (d) => String(d.charCodeAt(0) & 0xf)).match(NUMBER) ?? []).map((n) => n.replace(/[^0-9]/g, ''))

/** Whether [text] says a bleeped word of the video (a covered one too): a translation that does can't be approved. */
export function saysBleeped(text: string, words: Word[], bleeped: Set<number>): boolean {
  const keys = new Set([...withCovered(words, bleeped)].filter((k) => words[k]).map((k) => keyOf(words[k].text)))
  if (keys.size === 0) return false
  // A number said with its digits apart ("050-1234567") is the same number.
  const bare = [...keys].map((k) => numbersOf(k).join('')).filter((d) => d.length >= 4)
  return tokensOf(text).some((x) => hit(x.t, keys)) || (bare.length > 0 && numbersOf(text).some((n) => bare.some((d) => n.includes(d))))
}

/**
 * Whether the person approved [c]'s translation and the approval still holds: what is its own is as it was, and every word
 * bleeped now anywhere in the video was bleeped when it was given (so a bleep removed, or one more of the same word, keeps it,
 * and any other new word voids it).
 */
export function approved(c: Cue, words: Word[], bleeped: Set<number>, orphans: Orphans | undefined, cues: Cue[]): boolean {
  if (!c.ok) return false
  let was: unknown
  try { was = JSON.parse(c.ok) } catch { return false }
  if (!Array.isArray(was) || was.length !== 5 || !Array.isArray(was[4])) return false
  if (JSON.stringify(was.slice(0, 4)) !== JSON.stringify(approvalOwn(c, words, bleeped, orphans))) return false
  const then = new Set<unknown>(was[4]), now = bleepedKeys(cues, words, bleeped, orphans)
  return !!now && now.every((k) => then.has(k)) && !saysBleeped(c.tr ?? '', words, bleeped)
}

/**
 * A word as compared: NFC, no zero-width marks, no Hebrew points or Arabic diacritics, the punctuation around it gone, lower case.
 * In a Russian word, ё is е (both are written for it) and stress marks are gone, so a bleeped word typed either way is found.
 */
/** develop's rule for the quote after the prefix letters: one mark, a Hebrew letter after it. [analyse] also judges every subtitle by it (see [legacyMode]). */
const PREFIX_QUOTE_LEGACY = /^([ובכלמשה]{1,4})["״“”'׳‘’„«»(](?=[א-ת])/
/** While true, [normWord] drops the quote as develop did. [analyse] runs once as it is and once in this mode, hides what either run hides and warns if either warns: a text normalised the new way must not lose what the old way saw. */
let legacyMode = false
const inLegacy = <T>(f: () => T): T => { const was = legacyMode; legacyMode = true; try { return f() } finally { legacyMode = was } }
const foldRussian = (w: string) => w.replace(/[\u0300\u0301]/g, '').replace(/[\u0450\u0451]/g, '\u0435').replace(/\u045d/g, '\u0438')
const normWordOf = (w: string) =>
  w.normalize('NFC')
    .replace(/[­​-‏‪-‮⁠-⁤﻿]/g, '')
    .replace(/[֑-ׇֽֿׁׂًׅׄ-ٰٟـ]/g, '')
    .replace(/^[^\p{L}\p{N}\p{M}]+|[^\p{L}\p{N}\p{M}]+$/gu, '')
    // One to three quote marks after the prefix letters of a word ("ל\"רוני\"", "ל''רוני", "ל(\"רוני", "ל'Danny") are part of how it was typed, not of the word ("צה\"ל" stays; neither does a possessive: "שלמה's").
    .replace(legacyMode ? PREFIX_QUOTE_LEGACY : /^([ובכלמשה]{1,5})["״“”'׳‘’„«»(\[{<‹‚`´′‛＂＇]{1,3}(?=\p{L})(?![sS]$)/u, '$1')
    .toLowerCase()
    .replace(/^(?=.*[\u0400-\u052f]).*$/su, foldRussian)
/** What [normWord] worked out before (the same words are compared again and again). */
const normMemo = new Map<string, string>()
const normMemoLegacy = new Map<string, string>()
export const normWord = (w: string) => {
  if (w.length > 64) return normWordOf(w)
  const memo = legacyMode ? normMemoLegacy : normMemo
  let r = memo.get(w)
  if (r === undefined) {
    if (memo.size > 20000) memo.clear()
    r = normWordOf(w)
    memo.set(w, r)
  }
  return r
}
const normWordLegacy = (w: string) => inLegacy(() => normWord(w))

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
  return hitN(normWord(token), token, keys)
}
function hitN(n: string, token: string, keys: Set<string>): boolean {
  if (n === '') return keys.has('raw:' + token.trim())
  return [n, ...n.split(/[-־]+/).map(normWord).filter(Boolean)].some((p) => hitForms(p).some((f) => keys.has(f)))
}
/** [forms] with up to five prefix letters off ("וכשלרון"), for the exact text of a bleeped word. */
function hitForms(norm: string): string[] {
  const out = forms(norm)
  if (/^[֐-׿]/.test(norm)) for (let k = 2; k < 5 && norm.length > k + 2 && [...Array(k + 1).keys()].every((i) => HEBREW_PREFIX.includes(norm[i])); ) { k++; out.push(norm.slice(k)) }
  return out
}

export const tokensOf = (text: string) => [...text.matchAll(/\S+/g)].map((m) => ({ t: m[0], i: m.index! }))

// A retime ("Start here", "End here", a dragged edge) keeps a subtitle's words, so it can hold one that is no longer said while it is on
// screen. Another subtitle that is on screen while such a word is said must mask it or ask, as for a word that no subtitle holds. The holder
// keeps the word and is judged as before, and which words a subtitle holds is not changed: all of this only adds masking and warnings.

/**
 * Whether [w] is said while a subtitle at [start]..[end] is on screen: [CUE_SAID_MIN_MS] of it, from its start to its end, or more is in that
 * time. The one rule for which holders are on screen for a word ([orphansOf]) and for judging a word said under a line ([wordsSaidUnder]).
 */
const saidDuring = (start: number, end: number, w: Word) => { const [a, b] = mendedSpan(w); return Math.min(b, end) - Math.max(a, start) >= CUE_SAID_MIN_MS / 1000 - 0.0001 }

/**
 * The bleeped words that no subtitle holds, and apart from them ([off]) those that only subtitles off screen hold: not said while any
 * holder is on screen.
 */
export type Orphans = number[] & { off?: number[]; over?: Over[] }

/** While word [k] is said from [from] to [to], a line on screen may have to speak for it (see [overDrawn]; the app's `Align.Over`). */
export type Over = [k: number, from: number, to: number]

const shared = (start: number, end: number, from: number, to: number) => Math.min(end, to) - Math.max(start, from) >= CUE_SAID_MIN_MS / 1000 - 0.0001

/** Whether a part of [from]..[to] is not under any of [above]. */
function shows(from: number, to: number, above: Cue[]): boolean {
  let at = from
  for (const c of above.filter((c) => c.start < to && c.end > from).sort((a, b) => a.start - b.start)) {
    if (c.start - at >= CUE_SAID_MIN_MS / 1000 - 0.0001) return true
    at = Math.max(at, c.end)
  }
  return to - at >= CUE_SAID_MIN_MS / 1000 - 0.0001
}

/**
 * Where lines overlap, only the first of [cues] (in the list's order, see [cueAt]) that has the time is on screen, so a holder's time does not
 * say that it shows. The stretches of the bleeped words [all] that the other lines are judged for because of it: the part of a word's time that
 * a holder shares with a line that does not hold it, and the whole word when every holder that has it in its time is hidden while it is said.
 * Empty when no lines overlap. [Orphans.off] stays as it is: this is judged besides it. (The app's `Align.overDrawn`.)
 */
function overDrawn(cues: Cue[], all: Set<number>, words: Word[]): Over[] {
  let end = -Infinity
  if (![...cues].sort((a, b) => a.start - b.start).some((c) => { const hit = c.start < end; end = Math.max(end, c.end); return hit })) return []
  const over: Over[] = [], seen = new Set<string>()
  const add = (o: Over) => { if (!seen.has(o.join())) { seen.add(o.join()); over.push(o) } }
  const held = new Map<number, boolean>() // (a word some holder has the time of -> some holder is drawn while it is said)
  cues.forEach((c, i) => {
    for (const k of cueWi(c)) {
      const w = words[k]
      if (!w || !all.has(k) || !saidDuring(c.start, c.end, w)) continue
      const [a, b] = mendedSpan(w), from = Math.max(a, c.start), to = Math.min(b, c.end)
      if (cues.some((x) => !cueWi(x).includes(k) && shared(x.start, x.end, from, to))) add([k, from, to])
      held.set(k, !!held.get(k) || shows(from, to, cues.slice(0, i)))
    }
  })
  for (const [k, drawn] of held) if (!drawn) add([k, ...mendedSpan(words[k])])
  return over
}

/**
 * The bleeped words that no subtitle holds (a subtitle was deleted): they are still said, so a subtitle made by hand over them masks them too.
 * Apart from them, in [Orphans.off], the held ones that no holder is on screen for, worked out from the times of [words].
 */
export function orphansOf(cues: Cue[], bleeped: Set<number>, words: Word[]): Orphans {
  if (bleeped.size === 0) return []
  const owned = new Set<number>()
  for (const c of cues) for (const k of cueWi(c)) owned.add(k)
  const out: Orphans = [...bleeped].filter((k) => !owned.has(k))
  if (words) {
    const all = withCovered(words, bleeped)
    const held = new Set<number>(), shown = new Set<number>()
    for (const c of cues) for (const k of cueWi(c)) if (all.has(k) && words[k]) { held.add(k); if (saidDuring(c.start, c.end, words[k])) shown.add(k) }
    const off = [...held].filter((k) => !shown.has(k))
    if (off.length) out.off = off
    const over = overDrawn(cues, all, words)
    if (over.length) out.over = over
  }
  return out
}

/** What [orphans] holds, both lists, for a cache of what was worked out with them. */
export const orphansKey = (orphans: Orphans) => orphans.join(',') + '|' + (orphans.off?.join(',') ?? '') + '|' + (orphans.over?.join(';') ?? '')

/** Whether [c]'s text is its own words as said, one for one: a line of the recognizer that nothing was typed into. */
function asSaid(c: Cue, words: Word[]): boolean {
  const wi = cueWi(c), toks = tokensOf(c.text)
  return wi.length > 0 && toks.length === wi.length && wi.every((k, p) => !!words[k] && keyOf(words[k].text) === keyOf(toks[p].t))
}

/**
 * The words that [c] is also judged for, besides what [orphans] gives by their start: those said while it is on screen that it does not hold,
 * of the ones held only off screen ([Orphans.off]) and of those no subtitle holds that began before it appeared. None for a line that shows
 * its own words as said and is still around them ([aroundItsWords]): it says nothing new, and a recognizer's line may leave before a short
 * last word of its own, so the next such line is not asked about. Once retimed off its words it is judged like any typed line.
 */
function wordsSaidUnder(c: Cue, words: Word[], orphans: Orphans | undefined): number[] {
  if (!orphans) return []
  const wi = cueWi(c)
  const under = (k: number) => !!words[k] && !wi.includes(k) && saidDuring(c.start, c.end, words[k])
  const more = [...(orphans.off ?? []).filter(under), ...orphans.filter((k) => under(k) && words[k].start < c.start - 0.01)]
  return more.length && asSaid(c, words) && aroundItsWords(c, words) ? [] : more
}

/**
 * Whether [c] still sits around its own words as a recognizer's line can: it starts before its first word ends, and reaches at most
 * CUE_TAIL_MAX_MS past them, earlier or later. A line as said that does not was retimed. (Not asked: that it ends after its last word
 * starts. A recognizer's line may leave before that.)
 */
function aroundItsWords(c: Cue, words: Word[]): boolean {
  const at = cueWi(c).map((k) => mendedSpan(words[k])), to = at.map((x) => x[1]), reach = CUE_TAIL_MAX_MS / 1000 + 0.0001
  return c.start >= Math.min(...at.map((x) => x[0])) - reach && c.start <= Math.min(...to) && c.end <= Math.max(...to) + reach
}

/** The words that [c] is judged for because lines overlap ([Orphans.over]): those said under it that it does not hold, also for an untouched line. */
function wordsOverDrawn(c: Cue, words: Word[], orphans: Orphans | undefined): number[] {
  if (!orphans?.over) return []
  const wi = cueWi(c)
  return [...new Set(orphans.over.filter(([k, from, to]) => !!words[k] && !wi.includes(k) && shared(c.start, c.end, from, to)).map((o) => o[0]))]
}

/** The words with no subtitle yet that start inside [start, end] (what a subtitle made by hand there holds). */
export function unownedIn(cues: Cue[], words: Word[], start: number, end: number): number[] {
  const owned = new Set<number>()
  for (const c of cues) for (const k of cueWi(c)) owned.add(k)
  return words.map((w, k) => (!owned.has(k) && !isNoise(w.text) && w.start >= start - 0.01 && w.start < end ? k : -1)).filter((k) => k >= 0)
}

/**
 * The words with no subtitle yet that a new line made by hand at [start, end] holds (the app's `handWords`): those said in its time
 * ([unownedIn]), one still being said when it appears, and, when the next subtitle is what ended the line, those up to that subtitle's first
 * own word (a subtitle appears before its first word, so it cuts the line short of what is said there). A line that ended by its own length
 * takes nothing past its end: that is left for the next line made by hand.
 */
export function handWords(cues: Cue[], words: Word[], start: number, end: number): number[] {
  const own = (c: Cue) => cueWi(c).filter((k) => words[k])
  let next: Cue | undefined, prev: Cue | undefined
  for (const c of cues) {
    if (c.start > start) { if (!next || c.start < next.start) next = c }
    else if (!prev || c.start > prev.start) prev = c
  }
  let lo = start
  let hi = end
  // (10 ms past its start, as a word in a line's time is judged.)
  if (next && end >= next.start - 0.001 && own(next).length) hi = Math.max(end, Math.min(Math.min(...own(next).map((k) => words[k].start)) + 0.01, end + CUE_ORPHAN_REACH_MS / 1000))
  if (prev && start - prev.end <= CUE_JOIN_GAP_MS / 1000 && own(prev).length) lo = Math.min(start, Math.max(...own(prev).map((k) => words[k].end)))
  // A word some line's text shows is that line's. Else it is held by this line too when which of the two it is typed into can't be told:
  // its holder appears only after it is said, or it is said mostly under this line.
  const owners = new Map<number, Cue[]>()
  for (const c of cues) for (const k of cueWi(c)) if (words[k]) owners.set(k, [...(owners.get(k) ?? []), c])
  const free = (w: Word, k: number) => {
    const held = owners.get(k)
    if (!held) return w.start >= lo - 0.01 || w.end > start + 0.001
    if (held.some((c) => c.text.split(/\s+/).some((t) => keyOf(t) === keyOf(w.text)))) return false
    return (w.start < start && (w.start + w.end) / 2 > start) || (w.start >= lo - 0.01 && held.every((c) => c.start > w.start + 0.01))
  }
  return words.map((w, k) => (!isNoise(w.text) && w.start < hi && free(w, k) ? k : -1)).filter((k) => k >= 0)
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
const looksLike = (token: string, w: string) => looksLikeN(normWord(token), w)
const looksLikeN = (n: string, w: string) => !!w && (n.search(/[-־]/) < 0 ? [n] : [n, ...n.split(/[-־]+/).map(normWord)]).some((p) => partLooksLike(p, w))
/**
 * [partLooksLike0] for the part and the word, each with and without its Hebrew prefix letters ([forms]: "ודניי" for "דני"), and for the part
 * without a possessive "'s" ("phimor's" for "pimor").
 */
/** A possessive "'s" at the end of a word, with any of the apostrophe-like marks ' \u2019 \u2018 ` \u00B4 \u2032 \u201B \uFF02 \uFF07. */
const POSSESSIVE = /['\u2019\u2018`\u00B4\u2032\u201B\uFF02\uFF07]s$/
/** develop's possessive, used in [legacyMode] so the old run judges exactly as before. */
const POSSESSIVE_LEGACY = /['\u2019]s$/
const possessive = () => (legacyMode ? POSSESSIVE_LEGACY : POSSESSIVE)
/** Any quote, bracket or possessive mark of the old or the new rule: a text with none of them is normalised the same either way. */
const QUOTE_ANY = /["״“”'׳‘’„«»(\[{<‹‚`´′‛＂＇]/
const partLooksLike = (p: string, w: string) => {
  const wf = longForms(w)
  if (formsLookLike(longForms(p), wf)) return true
  const q = p.replace(possessive(), '')
  return q !== p && (q === w || formsLookLike(longForms(q), wf))
}
/** [forms], without the prefix-less ones under 3 letters (a two-letter rest is any word: "בי" of "אבי"). */
const longForms = (norm: string) => { const fs = forms(norm); if (norm.length > 4 && /^[֐-׿]/.test(norm) && [0, 1, 2].every((i) => HEBREW_PREFIX.includes(norm[i]))) { fs.push(norm.slice(3)); if (norm.length > 6 && HEBREW_PREFIX.includes(norm[3])) { fs.push(norm.slice(4)); if (norm.length > 7 && HEBREW_PREFIX.includes(norm[4])) fs.push(norm.slice(5)) } } return fs.length === 1 ? fs : fs.filter((f, i) => i === 0 || f.length >= 3) }
/** The first of each list is the text as it is (judged as before); a prefix-less form is judged tighter (one letter off at most): a short rest is near many words. */
const formsLookLike = (ps: string[], ws: string[]) => ps.some((a, i) => ws.some((b, j) => partLooksLike0(a, b, i > 0 || j > 0)))
/**
 * Whether the normalized token or part [n] is a word heard as is: itself, without a Hebrew prefix, or without a possessive "'s". A text
 * that is a bleeped one, or has a prefix-less form that is ([keys]), is heard only as it is: another prefix-less form of it may be a word heard, while it is the bleeped one.
 */
const isHeard = (n: string, heard: Set<string>, keys: Set<string>) => {
  if (heard.size === 0) return false
  const q = n.replace(possessive(), '')
  return heardAs(n, heard, keys) || (q !== n && heardAs(q, heard, keys))
}
const heardAs = (x: string, heard: Set<string>, keys: Set<string>) => heard.has(x) || (!forms(x).some((f) => keys.has(f)) && forms(x).some((f) => heard.has(f)))
const FIN: Record<string, string> = { 'ך': 'כ', 'ם': 'מ', 'ן': 'נ', 'ף': 'פ', 'ץ': 'צ' }
const FINAL_RE = /[ךםןףץ]/
const fold = (s: string) => (FINAL_RE.test(s) ? s.replace(/[ךםןףץ]/g, (c) => FIN[c]) : s)
const partLooksLike0 = (p0: string, w0: string, tight = false) => {
  const p = fold(p0), w = fold(w0)
  if (near(p, w) && (w.length > 1 || p.length <= 2)) return true
  if (p.length < 2 || w.length < 2) return false
  const lim = w.length >= 4 && !tight ? 2 : 1
  return Math.abs([...p].length - [...w].length) <= lim && editDistance(p, w) <= lim
}

/** The number of letters to change, add or take out to turn [a] into [b]; two letters next to each other swapped count as one (optimal string alignment). */
function editDistance(a: string, b: string): number {
  const x = [...a], y = [...b]
  let prev2: number[] = []
  let prev = Array.from({ length: y.length + 1 }, (_, j) => j)
  for (let i = 1; i <= x.length; i++) {
    const cur = [i]
    for (let j = 1; j <= y.length; j++) {
      let v = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x[i - 1] === y[j - 1] ? 0 : 1))
      if (i > 1 && j > 1 && x[i - 1] === y[j - 2] && x[i - 2] === y[j - 1]) v = Math.min(v, prev2[j - 2] + 1)
      cur[j] = v
    }
    prev2 = prev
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

/**
 * What the recording says of the bleeped words, worked out once for all subtitles (the app's `Align.Said`): the keys and normalized
 * texts of the bleeped words, and the texts said unbleeped and not cut out ("heard": a token that is one of them is a word heard as is).
 */
export interface Said { keys: Set<string>; norms: string[]; heard: Set<string>; /** The same worked out in [legacyMode]; absent when no word's text is normalised differently. */ legacy?: Said }
const cutsOf = new WeakMap<Word[], CutMap>()
/** Tells the masking which stretches of the video are cut out (a word mostly cut is not "heard"); call it with the recording's words before masking. */
export function setWordCuts(words: Word[], cuts: CutMap) { cutsOf.set(words, cuts) }
const saidMemo = new WeakMap<Word[], { bleeped: Set<number>; cuts: CutMap | undefined; said: Said }>()
function saidOf(words: Word[], bleeped: Set<number>): Said {
  const cuts = cutsOf.get(words)
  const m = saidMemo.get(words)
  if (m && m.bleeped === bleeped && m.cuts === cuts) return m.said
  const said = saidNow(words, bleeped, cuts)
  if (!legacyMode && words.some((w) => normWord(w.text) !== normWordLegacy(w.text))) said.legacy = inLegacy(() => saidNow(words, bleeped, cuts))
  saidMemo.set(words, { bleeped, cuts, said })
  return said
}
function saidNow(words: Word[], bleeped: Set<number>, cuts: CutMap | undefined): Said {
  const keys = new Set<string>(), norms = new Set<string>(), heard = new Set<string>()
  for (const k of bleeped) {
    const w = words[k]
    if (!w) continue
    keys.add(keyOf(w.text))
    const n = normWord(w.text)
    if (n) norms.add(n)
  }
  words.forEach((w, k) => {
    if (bleeped.has(k)) return
    if (cuts) { const [a, b] = wordSpan(w); if (covers(cuts, a, b)) return }
    heard.add(normWord(w.text))
  })
  return { keys, norms: [...norms], heard }
}
/** What [analyse] worked out for a subtitle (a cue object is replaced when it is edited), good while the words, bleeps, orphans and [Said] stay the same. */
const analyseMemo = new WeakMap<Cue, { text: string; start: number; end: number; wi: number[] | undefined; words: Word[]; bleeped: Set<number>; orphans: number[] | undefined; more: number[]; under: number[]; said: Said; result: ReturnType<typeof analyseNow> }>()
/** Whether two lists of word numbers hold the same ones (an `orphans` array is new on every edit, its content seldom is). */
const sameList = (a: number[] | undefined, b: number[] | undefined) => a === b || (!!a && !!b && a.length === b.length && a.every((x, i) => x === b[i]))
function analyse(cue: Cue, words: Word[], bleepedSet: Set<number>, orphans?: Orphans) {
  const bleeped = withCovered(words, bleepedSet)
  const said = bleeped.size > 0 ? saidOf(words, bleeped) : null
  const more = wordsSaidUnder(cue, words, orphans), under = wordsOverDrawn(cue, words, orphans)
  const m = analyseMemo.get(cue)
  if (said && m && m.text === cue.text && m.start === cue.start && m.end === cue.end && m.wi === cue.wi && m.words === words && m.bleeped === bleeped && sameList(m.orphans, orphans) && sameList(m.more, more) && sameList(m.under, under) && m.said === said) return m.result
  const run = (o: number[] | undefined, during?: Set<number>) => analyseReach(cue, words, bleeped, o, said, during)
  let result = withSaidUnder(run, orphans, more)
  if (under.some((k) => !more.includes(k))) {
    const x = withSaidUnder(run, orphans, [...new Set([...more, ...under])])
    result = { tokens: result.tokens, masked: new Set([...result.masked, ...x.masked]), warn: result.warn || x.warn }
  }
  if (said) analyseMemo.set(cue, { text: cue.text, start: cue.start, end: cue.end, wi: cue.wi, words, bleeped, orphans, more, under, said, result })
  return result
}
/**
 * [run] with [orphans] alone, and with [more] (see [wordsSaidUnder]) again, counting them as said in the line's time: what either run masks
 * is masked, and either run's warning is the warning. So [more] only ever adds.
 */
function withSaidUnder(run: (orphans: number[] | undefined, during?: Set<number>) => ReturnType<typeof analyseNow>, orphans: number[] | undefined, more: number[]) {
  const r = run(orphans)
  if (!more.length) return r
  const x = run([...new Set([...(orphans ?? []), ...more])], new Set(more))
  return { tokens: r.tokens, masked: new Set([...r.masked, ...x.masked]), warn: r.warn || x.warn }
}
/** For tests (splitmask.cjs): a line judged over its own shown time only, the rule [analyseReach] adds to. */
export function analyseOwnTime(cue: Cue, words: Word[], bleepedSet: Set<number>, orphans?: Orphans) {
  const bleeped = withCovered(words, bleepedSet)
  const said = bleeped.size > 0 ? saidOf(words, bleeped) : null
  const r = withSaidUnder((o, during) => analyseBoth(cue, words, bleeped, o, said, false, during), orphans, wordsSaidUnder(cue, words, orphans))
  return { masked: r.masked, warn: r.warn }
}
/**
 * [analyseBoth] as it is (the line's own time). A line may also hold words that do not start in that time (see [handWords]), so it is then
 * judged once more as holding only those that do. And again over the time its words say it covers: from CUE_ORPHAN_LEAD_MS before its first own
 * word to CUE_ORPHAN_REACH_MS past the later of its end and its last own word's. A line appears and leaves apart from its words, so its
 * display time alone says too little of which words were said under it. What either run masks is masked, and either run's warning is the
 * warning, but the second run does not warn on a line whose every token is, exactly, an unbleeped word the line holds (nothing was typed
 * into it). A line that starts and ends exactly with its own words is taken as it is.
 */
function analyseReach(cue: Cue, words: Word[], bleeped: Set<number>, orphans: number[] | undefined, sd: Said | null, during?: Set<number>) {
  let r = analyseBoth(cue, words, bleeped, orphans, sd, false, during)
  const own = cueWi(cue).filter((k) => words[k])
  // (A line with no word of its own already takes every bleeped word of the video as said in it.)
  if (!own.length) return r
  const toks = r.tokens
  // Every token is, exactly, an unbleeped word the line holds, in their order: nothing was typed into it.
  const wi = cueWi(cue), al = alignCue(toks.map((x) => x.t), wi, words)
  const asSaid = toks.length > 0 && toks.every((x, p) => { const q = al.tok[p]; return q >= 0 && (p === 0 || q > al.tok[p - 1]) && !bleeped.has(wi[q]) && !!words[wi[q]] && keyOf(x.t) === keyOf(words[wi[q]].text) })
  // A line may hold words that do not start in its own time (one said across its start, or past its end): a token typed into it must
  // not pass as one of those, so the line is also judged as holding only the words that do, the bleeped ones among the others as
  // words no subtitle holds.
  const inTime = own.filter((k) => words[k].start >= cue.start - 0.01 && words[k].start < cue.end + 0.01)
  // (Only for words said partly in its time, or up to 1 s past its end: one a retime left wholly behind is the line's as before.)
  const rest = own.filter((k) => !inTime.includes(k))
  const across = rest.every((k) => (words[k].start < cue.start && words[k].end > cue.start) || (inTime.length > 0 && words[k].start >= cue.end && words[k].start < cue.end + 1))
  // (Not needed for a text that is the line's own words, all of them, at least one said in its time: an untouched line.)
  const untouched = asSaid && inTime.length > 0 && (toks.length === own.length || toks.every((_, p) => inTime.includes(wi[al.tok[p]])))
  if (rest.length && across && !untouched) {
    const out = rest.filter((k) => bleeped.has(k))
    const x = analyseBoth({ ...cue, wi: inTime }, words, bleeped, [...(orphans ?? []), ...out], sd, false, during)
    r = { tokens: toks, masked: new Set([...r.masked, ...x.masked]), warn: r.warn || x.warn }
  }
  if (!orphans?.length) return r
  const first = Math.min(...own.map((k) => words[k].start)), last = Math.max(...own.map((k) => words[k].end))
  if (Math.abs(cue.start - first) <= 0.001 && Math.abs(cue.end - last) <= 0.001) return r
  const start = Math.min(cue.start, first - CUE_ORPHAN_LEAD_MS / 1000), end = Math.max(cue.end, last) + CUE_ORPHAN_REACH_MS / 1000
  const inside = (a: number, b: number) => (k: number) => !!words[k] && !own.includes(k) && words[k].start >= a - 0.01 && words[k].start < b + 0.01
  if (orphans.filter(inside(start, end)).length === orphans.filter(inside(cue.start, cue.end)).length) return r
  const w = analyseBoth({ ...cue, start, end }, words, bleeped, orphans, sd, true, during)
  const masked = new Set([...r.masked, ...w.masked])
  let warn = r.warn || (!asSaid && w.warn)
  // Bleeped words no subtitle holds, said after the line left but soon after its own words: it may have been typed for them too, so it is also judged as holding them.
  const after = orphans.filter((k) => !!words[k] && !own.includes(k) && words[k].start >= cue.end - 0.01 && words[k].start < last + CUE_ORPHAN_LEAD_MS / 1000)
  if (!asSaid && after.length) {
    // (With every word between its own and them, so that a word for a word still lines up.)
    const wi = [...cueWi(cue)]
    for (let k = Math.max(...own) + 1; k <= Math.max(...after); k++) if (words[k] && !isNoise(words[k].text) && !wi.includes(k)) wi.push(k)
    const x = analyseBoth({ ...cue, start, end, wi }, words, bleeped, orphans, sd, true, during)
    for (const p of x.masked) masked.add(p)
    warn ||= x.warn
  }
  return { tokens: toks, masked, warn }
}
/** [analyseNow] as it is, and again in [legacyMode]: what either run masks is masked, and either run's warning is the warning. */
function analyseBoth(cue: Cue, words: Word[], bleeped: Set<number>, orphans: number[] | undefined, sd: Said | null, stretched = false, during?: Set<number>) {
  const r = analyseNow(cue, words, bleeped, orphans, sd, stretched, during)
  if (!sd || sd.keys.size === 0) return r
  // The old run is skipped only when nothing in the raw text can be normalised differently (a part-agnostic check: parts of a hyphen or maqaf word are normalised on their own).
  // (Tested on the NFC form, as [normWord] works on it: U+1FEF and U+1FFD become ` and ´.)
  if (!sd.legacy && !QUOTE_ANY.test(cue.text.normalize('NFC'))) return r
  const l = inLegacy(() => analyseNow(cue, words, bleeped, orphans, sd.legacy ?? sd, stretched, during))
  return { tokens: r.tokens, masked: new Set([...r.masked, ...l.masked]), warn: r.warn || l.warn }
}
function analyseNow(cue: Cue, words: Word[], bleeped: Set<number>, orphans: number[] | undefined, sd: Said | null, stretched: boolean, during?: Set<number>) {
  const tokens = tokensOf(cue.text)
  const masked = new Set<number>()
  const wi = cueWi(cue)
  const mine = wi.filter((k) => bleeped.has(k) && words[k])
  const starts = (k: number) => words[k].start >= cue.start - 0.01 && words[k].start < cue.end + 0.01
  const orph = (orphans ?? []).filter((k) => words[k] && !wi.includes(k) && (starts(k) || !!during?.has(k)))
  // A bleeped word that no subtitle holds, said in none of this one's words and outside its time: a token it was typed as (one that goes with none of its words) is hidden too.
  const far = (orphans ?? []).filter((k) => words[k] && !wi.includes(k) && !orph.includes(k))
  // A subtitle with no word of its own (made by hand, or imported): any bleeped word of the video may have been typed into it, in time or not.
  const any = wi.some((k) => words[k]) ? [] : [...bleeped].filter((k) => words[k]).sort((a, b) => a - b)
  // Every bleeped word of the video, typed into any subtitle: a token that says one is hidden, unless it is exactly the text of its own unbleeped word (a prefix of it or another spelling is not).
  const allKeys = sd ? sd.keys : new Set<string>()
  const allNorm = sd ? sd.norms : []
  const ns = allKeys.size === 0 ? [] : tokens.map((x) => normWord(x.t))
  const typed = allKeys.size > 0 && tokens.some((x, p) => hitN(ns[p], x.t, allKeys) || allNorm.some((w) => looksLikeN(ns[p], w)))
  if (mine.length === 0 && orph.length === 0 && far.length === 0 && any.length === 0 && !typed) return { tokens, masked, warn: false }
  // The texts said in the recording, not bleeped and not cut out: a token that is one of them is a word heard as is, not a respelling to warn for.
  const heardSet = sd ? sd.heard : new Set<string>()
  const heard = (t: string) => isHeard(normWord(t), heardSet, allKeys)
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
      // A bleeped word with a namesake among the unbleeped words, and a token that is none of the words: which of the two was typed over can't be told.
      // (The namesake may also be the neighbour's, said within 1 s of the line: a line typed by hand can hold its text.)
      const mineKeys = new Set(mine.map((k) => keyOf(words[k].text)))
      const twin = words.some((w, j) => !bleeped.has(j) && (wi.includes(j) || (w.end > cue.start - 1 && w.start < cue.end + 1)) && mineKeys.has(keyOf(w.text)))
      if (twin && tokens.some((_, p) => al.tok[p] < 0 || al.weak.has(al.tok[p]))) warn = true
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
    // (Over a stretched time, and for a word counted from [during], a token that is, exactly, an unbleeped word of the line's own does not
    // stand for that word's namesake.)
    const al = (stretched || during) && wi.some((k) => words[k]) ? alignCue(tokens.map((x) => x.t), wi, words) : null
    const ownWord = (p: number) => { const q = al ? al.tok[p] : -1; return q >= 0 && !bleeped.has(wi[q]) && !!words[wi[q]] && keyOf(tokens[p].t) === keyOf(words[wi[q]].text) }
    const noHit = (k: number) => !tokens.some((x, p) => !((stretched || during?.has(k)) && ownWord(p)) && hit(x.t, new Set([keyOf(words[k].text)])))
    if (orph.some(noHit)) warn = true
    // (A word counted from [during] typed as it was does not stand for a second spelling of it beside it: a token that is nobody's asks.)
    if (orph.some((k) => during?.has(k)) && tokens.some((x, p) => !masked.has(p) && !ownWord(p) && !!normWord(x.t) && !heard(x.t))) warn = true
  }
  if (typed && any.length === 0) {
    const al = wi.some((k) => words[k]) ? alignCue(tokens.map((x) => x.t), wi, words) : null
    tokens.forEach((x, p) => {
      if (masked.has(p)) return
      // The text of the unbleeped word of its own that the token goes with strongly (none: it is new, or only near).
      const own = al && al.tok[p] >= 0 && !al.weak.has(al.tok[p]) && !bleeped.has(wi[al.tok[p]]) && words[wi[al.tok[p]]] ? keyOf(words[wi[al.tok[p]]].text) : null
      if (own === null) {
        if (hitN(ns[p], x.t, allKeys)) masked.add(p)
        else if (!isHeard(ns[p], heardSet, allKeys) && allNorm.some((w) => looksLikeN(ns[p], w))) warn = true
      } else {
        // A token that is joined (hyphen, maqaf) holds, besides its own word, a part of another: that part is judged the same way.
        for (const part of ns[p].split(/[-־]+/).map(normWord)) {
          if (!part) continue
          const fs = forms(part)
          if (part === own) continue
          if (fs.some((f) => allKeys.has(f))) masked.add(p)
          else if (!isHeard(part, heardSet, allKeys) && allNorm.some((w) => partLooksLike(part, w))) warn = true
        }
      }
    })
  }
  if (tokens.length === 0) warn = false
  return { tokens, masked, warn }
}

/**
 * The cue's text with its bleeped words as ****, the punctuation around them kept (always 4 stars, as the app, so the
 * length doesn't hint at the word). By the subtitle's own words (see [Cue.wi]); once its text was edited, also every token
 * that says what one of them said, and its words by place when they still fit the text one to one.
 */
export function maskCue(cue: Cue, words: Word[], bleeped: Set<number>, orphans?: Orphans): string {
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
export const maskWarning = (cue: Cue, words: Word[], bleeped: Set<number>, orphans?: Orphans) => bleeped.size > 0 && analyse(cue, words, bleeped, orphans).warn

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
export function splitCue(cue: Cue, at: number, words: Word[], bleeped?: Set<number>, orphans?: Orphans): [Cue, Cue] | null {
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
  const first: Cue = { ...cue, end: t, text: textA, tr: undefined, trs: undefined, trm: undefined, ok: undefined, pend: undefined, kept: undefined, wi: w1 }
  const second: Cue = { ...cue, id: newCueId(), start: t, text: textB, tr: undefined, trs: undefined, trm: undefined, ok: undefined, pend: undefined, kept: undefined, wi: w2, speaker: cue.speaker }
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
export function splitCueAtTime(cue: Cue, time: number, words: Word[], bleeped?: Set<number>, orphans?: Orphans): [Cue, Cue] | null {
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
