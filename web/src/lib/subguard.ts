// Guards against what Whisper makes up: loops (a word or a phrase said over and over), windows that are mostly such a loop, and
// the stock lines it learned from subtitle files ("Subtitles by ...", "Thanks for watching"), which it writes for sound that has no
// speech. whisper.cpp (the Android app) has these guards built in (temperature fallback, the entropy / compression-ratio, log-probability
// and no-speech thresholds); Transformers.js has none of them, so the web checks each window's words after the recognizer. Pure (no DOM,
// no imports but a type), so tests/subguard.cjs runs this file in Node as it is.
import type { Word } from './subtitles'

/** A word as compared: letters and digits only (no punctuation, no Hebrew points), lower case, the Hebrew final letters as their open forms. */
export function norm(s: string): string {
  return s.normalize('NFKD').replace(/[֑-ׇً-ٰٟ]/g, '').replace(/[^\p{L}\p{N}]/gu, '').toLowerCase()
    .replace(/ך/g, 'כ').replace(/ם/g, 'מ').replace(/ן/g, 'נ').replace(/ף/g, 'פ').replace(/ץ/g, 'צ')
}

/** Said at most this many times in a row (a real "כן כן כן" is three; four or more may be the recognizer stuck, see [Evidence]). */
export const MAX_RUN = 3
/** A phrase of 2 to 8 words said at most this many times in a row (a chant or a chorus is repeated four times, a loop goes on). */
export const MAX_PHRASE = 4
/** Faster than this many words a second is not speech. */
export const MAX_RATE = 7.5
/** A word that lasts less than this many seconds on average is not a spoken one. */
export const MIN_WORD = 0.1
/** The floor of "quiet": under this mean square (about -50 dBFS) the sound is too quiet to be speech. */
export const QUIET = 1e-5
/** A span is quiet when it is also this many dB under the window's loud frames (the worker measures it). */
export const QUIET_DB = 25

/**
 * What the guards know besides the text. A repeat is never cut, and a window never dropped, on its words alone (songs, chants, "לא לא לא לא"
 * are real speech): a run is a loop only with evidence from the sound or the recognizer.
 *  - [capped]: the decode stopped at its token cap (a loop is what fills it); a run that reaches the end of the output is then a loop;
 *  - [isQuiet]: the sound from [start] to [end] seconds is quiet (a loop or a stock line made up for silence);
 *  - the run's own timing is not that of speech (a word lasts under [MIN_WORD] on average, or more than [MAX_RATE] words a second).
 */
export type Evidence = { capped?: boolean; isQuiet?: (start: number, end: number) => boolean }

/** True when the timing of these words is not that of a person speaking. */
export function unphysical(run: Word[]): boolean {
  if (run.length === 0) return false
  const span = run[run.length - 1].end - run[0].start
  const dur = run.reduce((a, x) => a + Math.max(0, x.end - x.start), 0) / run.length
  return dur < MIN_WORD || span <= 0 || run.length / span > MAX_RATE
}

export type Collapsed = {
  words: Word[]
  /** How many of the kept words are copies kept of a loop (the first copies of what was cut): not real speech by themselves. */
  loopKept: number
  /** The start of the first copy of the loop that reaches the last word of the output (the tail loop), or -1 when the output does not end in one that was cut. */
  tailAt: number
}

/**
 * The words with loops cut: a word repeated more than [MAX_RUN] times in a row keeps [MAX_RUN], a phrase of 2 to 8 words repeated
 * more than [MAX_PHRASE] times in a row keeps [MAX_PHRASE] copies. The first copies keep their own times. With [proof] a run is cut only
 * where it returns true for the run's words ([tail]: the run reaches the last word); without it every such run is.
 */
export function collapseInfo(words: Word[], proof?: (run: Word[], tail: boolean) => boolean): Collapsed {
  let w = words.slice()
  // Parallel to w: true for the copies kept of a loop.
  let mark: boolean[] = words.map(() => false)
  let tailAt = -1
  const key = (x: Word) => norm(x.text)
  // Phrases first (a word run is a phrase of one), the longest first, until nothing changes.
  for (let changed = true, rounds = 0; changed && rounds < 8; rounds++) {
    changed = false
    for (let n = 8; n >= 1; n--) {
      const max = n === 1 ? MAX_RUN : MAX_PHRASE
      for (let i = 0; i + n * (max + 1) <= w.length; i++) {
        // How many times the n words from i repeat one after the other.
        let reps = 1
        for (;;) {
          const at = i + reps * n
          if (at + n > w.length) break
          let same = true
          for (let j = 0; j < n; j++) if (key(w[at + j]) !== key(w[i + j]) || key(w[i + j]) === '') { same = false; break }
          if (!same) break
          reps++
        }
        if (reps > max) {
          const tail = i + reps * n === w.length
          if (proof && !proof(w.slice(i, i + reps * n), tail)) { i += reps * n - 1; continue }
          if (tail) tailAt = tailAt < 0 ? w[i].start : Math.min(tailAt, w[i].start)
          for (let j = i; j < i + max * n; j++) mark[j] = true
          mark = [...mark.slice(0, i + max * n), ...mark.slice(i + reps * n)]
          w = [...w.slice(0, i + max * n), ...w.slice(i + reps * n)]
          changed = true
        }
      }
    }
  }
  return { words: w, loopKept: mark.filter(Boolean).length, tailAt }
}

/** Loops cut wherever (no evidence asked): for tests and for text that is known to be a stuck recognizer's. */
export const collapseLoops = (words: Word[]): Word[] => collapseInfo(words).words

export type Verdict = 'ok' | 'loop' | 'fast' | 'stock'

/**
 * Lines Whisper writes for sound with no speech (the end of a video, music, silence), by language. Each is anchored at both ends (the
 * whole window is the line) and a credit needs its credit ("by X"), so a sentence that only begins like one is speech. Even a match is
 * dropped only where the sound is quiet ([Evidence.isQuiet]): the text alone never decides.
 */
const STOCK: RegExp[] = [
  /^(תרגום )?(וכתוביות|כתוביות) (על ידי|ע["״']י) [^,]{1,40}$/,
  /^תרגום וכתוביות על ידי הקהילה של amara\.org$/,
  /^כתוביות על ידי הקהילה של amara\.org$/,
  /^תודה רבה על הצפייה$/,
  /^תודה על הצפייה$/,
  /^תודה שצפיתם$/,
  /^לא לשכוח לעשות לייק ולהירשם לערוץ$/,
  /^thanks? for watching[.!]?$/,
  /^thank you for watching[.!]?$/,
  /^(subtitles|captions) (made )?by the amara\.org community$/,
  /^please subscribe[.!]?$/,
  /^ترجمة نانسي قنقر$/,
  /^اشتركوا في القناة$/,
  /^شكرا لمشاهدتكم$/,
]
/** An English credit, with the credit's name written as a name (capitalised: "Subtitles by John Smith"); "subtitles by default" is a sentence. Matched on the text as written. */
const CREDIT_EN = /^(Subtitles|Captions|Translated) by [A-Z][\w.'-]*( [A-Z][\w.'-]*){0,3}$/

/** True when the whole window is one of the lines Whisper makes up for silence. */
export function isStock(words: Word[]): boolean {
  const raw = words.map((x) => x.text.trim()).join(' ').replace(/\s+/g, ' ').replace(/^[.…!?,\s]+|[.…!?,\s]+$/g, '')
  return CREDIT_EN.test(raw) || STOCK.some((r) => r.test(raw.toLowerCase()))
}

/**
 * The words to keep from a window the recognizer gave ([winSec] seconds of sound), and what the page should do. A rule above all: speech that
 * was there is never dropped or rewritten for a guess from its words alone.
 *  - loops are cut only with evidence ([Evidence]) and what is around them is kept;
 *  - a window with nothing but a (proven) loop is dropped; with even one word of its own, that is kept;
 *  - a stock line is dropped only if [Evidence.isQuiet] says the sound under it is quiet;
 *  - a window faster than speech keeps its words (the verdict says it is doubtful).
 * Verdict: 'loop' when the proven loops are 40% or more of what was said (or the window is a few words said over and over, proven by the sound or the cap),
 * 'fast' when more words came than anyone can say, 'stock' for a stock line, else 'ok'.
 * [tailAt]: where the loop at the end of the output begins (seconds into the window; the start of its first copy), -1 when there is none. The kept words
 * still hold the first copies: the page filters them when it restarts the window at [tailAt].
 */
export function guardWords(words: Word[], winSec: number, ev: Evidence = {}): { words: Word[]; verdict: Verdict; tailAt: number } {
  const toks = words.filter((x) => norm(x.text) !== '')
  if (toks.length === 0) return { words, verdict: 'ok', tailAt: -1 }
  if (isStock(words)) {
    if (ev.isQuiet && ev.isQuiet(words[0].start, words[words.length - 1].end)) return { words: [], verdict: 'stock', tailAt: -1 }
    return { words, verdict: 'stock', tailAt: -1 }
  }
  const proof = (run: Word[], tail: boolean) => (!!ev.capped && tail) || (!!ev.isQuiet && ev.isQuiet(run[0].start, run[run.length - 1].end)) || unphysical(run)
  const c = collapseInfo(words, proof)
  const kept = c.words.filter((x) => norm(x.text) !== '').length
  let verdict: Verdict = 'ok'
  if (toks.length >= 8 && kept / toks.length < 0.6) verdict = 'loop'
  // Few different words in many: a loop with small variations (a stuck recognizer rarely repeats to the letter); with the cap or the timing of a loop behind it.
  else if (toks.length >= 12 && new Set(toks.map((x) => norm(x.text))).size / toks.length < 0.25 && (!!ev.capped || unphysical(words))) verdict = 'loop'
  else if (winSec >= 5 && toks.length / winSec > MAX_RATE) verdict = 'fast'
  if (verdict === 'loop' && kept - c.loopKept <= 0) return { words: [], verdict, tailAt: c.tailAt }
  return { words: c.words, verdict, tailAt: c.tailAt }
}

/** The verdict of [guardWords] alone. */
export const judge = (words: Word[], winSec: number, ev: Evidence = {}): Verdict => guardWords(words, winSec, ev).verdict

/** At most this many restarts at a loop's start in one stretch of sound (then the rest is moved on from, its words kept). */
export const MAX_LOOP_RESTARTS = 3

export type Plan = {
  /** The words to keep from this decode (times in the window). */
  keep: Word[]
  /** Where to decode again, seconds into the window (the next window starts there), or null: move on to the next window. */
  restartAt: number | null
  /** The restart is at a loop's start (it counts against [MAX_LOOP_RESTARTS]). */
  atLoop: boolean
  verdict: Verdict
}

/**
 * What to do with one decode of a window. [ev.capped]: it stopped at its token cap, so the sound after its last word was never decoded.
 *  - Its output ends in a proven loop that follows words of its own: keep those words and decode again from where the loop begins (the loop is
 *    what filled the budget; what follows it was never heard). Never more than [MAX_LOOP_RESTARTS] times in a row, then everything there is is kept.
 *  - Else, a cap in real speech: the last word is cut off, so keep the words before it and decode again from it (as long as it moves on by a third of a window).
 *  - Else: keep what the guards leave and move on. No sound is skipped without its words being kept.
 * [loopRestarts]: how many restarts at a loop's start there were already in this stretch.
 */
export function planWindow(words: Word[], winSec: number, ev: Evidence, loopRestarts = 0): Plan {
  const g = guardWords(words, winSec, ev)
  const capped = !!ev.capped && words.length > 1
  if (capped && g.tailAt >= 0.25 && g.tailAt < winSec - 1 && loopRestarts < MAX_LOOP_RESTARTS) {
    const own = g.words.filter((w) => w.start < g.tailAt)
    if (own.length > 0) return { keep: own, restartAt: Math.max(g.tailAt - 0.15, 0.25), atLoop: true, verdict: g.verdict }
  }
  if (capped && g.tailAt < 0) {
    // Real speech filled the budget (fast speech fills it in no less than about 15 s; a loop on music or noise fills it early).
    const cutStart = words[words.length - 1].start
    if (cutStart >= Math.min(10, winSec / 3) && cutStart < winSec - 1) {
      return { keep: guardWords(words.slice(0, -1), winSec, ev).words, restartAt: Math.max(cutStart - 0.15, 0.25), atLoop: false, verdict: g.verdict }
    }
  }
  return { keep: g.words, restartAt: null, atLoop: false, verdict: g.verdict }
}
