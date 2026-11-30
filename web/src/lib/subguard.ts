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

/** Said at most this many times in a row (a real "כן כן כן" is three; four or more is the recognizer stuck). */
export const MAX_RUN = 3
/** A phrase of 2 to 8 words said at most this many times in a row (a chant or a chorus is repeated four times, a loop goes on). */
export const MAX_PHRASE = 4
/** Faster than this many words a second over a long window is not speech. */
export const MAX_RATE = 7.5
/** Under this mean square (about -50 dBFS) the sound under a line is too quiet to be speech: only there is a stock line dropped. */
export const QUIET = 1e-5

export type Collapsed = {
  words: Word[]
  /** How many of the kept words are copies kept of a loop (the first copies of what was cut): not real speech by themselves. */
  loopKept: number
  /** The start of the first copy of the first loop (where the loop begins), or -1 when nothing was cut. */
  cutAt: number
}

/**
 * The words with loops cut: a word repeated more than [MAX_RUN] times in a row keeps [MAX_RUN], a phrase of 2 to 8 words repeated
 * more than [MAX_PHRASE] times in a row keeps [MAX_PHRASE] copies. The first copies keep their own times.
 */
export function collapseInfo(words: Word[]): Collapsed {
  let w = words.slice()
  // Parallel to w: true for the copies kept of a loop.
  let mark: boolean[] = words.map(() => false)
  let cutAt = -1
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
          const first = w[i].start
          cutAt = cutAt < 0 ? first : Math.min(cutAt, first)
          for (let j = i; j < i + max * n; j++) mark[j] = true
          mark = [...mark.slice(0, i + max * n), ...mark.slice(i + reps * n)]
          w = [...w.slice(0, i + max * n), ...w.slice(i + reps * n)]
          changed = true
        }
      }
    }
  }
  return { words: w, loopKept: mark.filter(Boolean).length, cutAt }
}

export const collapseLoops = (words: Word[]): Word[] => collapseInfo(words).words

export type Verdict = 'ok' | 'loop' | 'fast' | 'stock'

/**
 * Lines Whisper writes for sound with no speech (the end of a video, music, silence), by language. Each is anchored at both ends (the
 * whole window is the line) and a credit needs its credit ("by X"), so a sentence that only begins like one is speech. Even a match is
 * dropped only where the sound is quiet ([guardWords]'s isQuiet): the text alone never decides.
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
  /^subtitles by [^,]{1,60}$/,
  /^(subtitles|captions) (made )?by the amara\.org community$/,
  /^please subscribe[.!]?$/,
  /^ترجمة نانسي قنقر$/,
  /^اشتركوا في القناة$/,
  /^شكرا لمشاهدتكم$/,
]

/**
 * What to make of one window's words ([winSec] seconds of sound): 'loop' when what is left after the loops are cut is a small
 * share of what was said (the window is the recognizer stuck), 'fast' when more words came than anyone can say, 'stock' when the whole
 * window is one of the lines it makes up for silence. 'ok' otherwise.
 */
export function judge(words: Word[], winSec: number): Verdict {
  const toks = words.map((x) => norm(x.text)).filter((x) => x !== '')
  if (toks.length === 0) return 'ok'
  const joined = words.map((x) => x.text.trim()).join(' ').replace(/\s+/g, ' ').replace(/^[.…!?,\s]+|[.…!?,\s]+$/g, '').toLowerCase()
  if (STOCK.some((r) => r.test(joined))) return 'stock'
  const kept = collapseLoops(words).filter((x) => norm(x.text) !== '').length
  if (toks.length >= 8 && kept / toks.length < 0.6) return 'loop'
  // Few different words in many: a loop with small variations (a stuck recognizer rarely repeats to the letter).
  if (toks.length >= 12 && new Set(toks).size / toks.length < 0.25) return 'loop'
  if (winSec >= 5 && toks.length / winSec > MAX_RATE) return 'fast'
  return 'ok'
}

/**
 * The words to keep from a window the recognizer gave. A rule above all: speech that was there is never dropped for a guess.
 *  - loops are cut and what is around them kept (a window of 33 real words and a loop at its end keeps the 33);
 *  - a window that is only a loop (under 3 words of its own after the cut) is dropped, whatever its length;
 *  - a window faster than speech keeps its words (cut of loops); the page's retry and the verdict say it is doubtful;
 *  - a stock line is dropped only if [isQuiet] says the sound under it (from its first word's start to its last word's end) is quiet;
 *    without it, or on any sound, it stays.
 * [cutAt]: where the loop began (seconds into the window), -1 when nothing was cut.
 */
export function guardWords(words: Word[], winSec: number, isQuiet?: (start: number, end: number) => boolean): { words: Word[]; verdict: Verdict; cutAt: number } {
  const v = judge(words, winSec)
  if (v === 'stock' && isQuiet && words.length > 0 && isQuiet(words[0].start, words[words.length - 1].end)) return { words: [], verdict: v, cutAt: -1 }
  const c = collapseInfo(words)
  if (v === 'loop') {
    const own = c.words.filter((x) => norm(x.text) !== '').length - c.loopKept
    if (own < 3 || judge(c.words, winSec) === 'loop') return { words: [], verdict: v, cutAt: 0 }
  }
  return { words: c.words, verdict: v, cutAt: c.cutAt }
}
