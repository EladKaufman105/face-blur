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

/** Said at most this many times in a row (a real "כן כן כן" is three; more is the recognizer stuck). */
export const MAX_RUN = 3
/** A phrase of 2 to 8 words said at most this many times in a row. */
export const MAX_PHRASE = 2
/** Faster than this many words a second over a long window is not speech. */
export const MAX_RATE = 7.5

/**
 * The words with loops cut: a word repeated more than [MAX_RUN] times in a row keeps [MAX_RUN], a phrase of 2 to 8 words repeated
 * more than [MAX_PHRASE] times in a row keeps [MAX_PHRASE] copies. The first copies keep their own times.
 */
export function collapseLoops(words: Word[]): Word[] {
  let w = words.slice()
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
          w = [...w.slice(0, i + max * n), ...w.slice(i + reps * n)]
          changed = true
        }
      }
    }
  }
  return w
}

export type Verdict = 'ok' | 'loop' | 'fast' | 'stock'

/** Lines Whisper writes for sound with no speech (the end of a video, music, silence), by language. Whole-window matches only. */
const STOCK: RegExp[] = [
  /^(תרגום )?(וכתוביות|כתוביות)( ב?תרגום)?( על ידי| ע["״']י| של)? ?.{0,40}$/,
  /^(כתוביות|תרגום) (על ידי|ע["״']י) .{0,40}$/,
  /^תודה (רבה )?(על )?(ה)?צפייה$/,
  /^תודה שצפיתם$/,
  /^לא לשכוח (ל)?(עשות )?(לייק|להירשם)/,
  /^thanks? (you )?for watching[.!]?$/,
  /^thank you for watching[.!]?$/,
  /^subtitles? by .{0,60}$/,
  /^(subtitles|captions) (made )?by the amara\.org community$/,
  /^please subscribe[.!]?$/,
  /^ترجمة .{0,40}$/,
  /^اشتركوا في القناة$/,
  /^شكرا لمشاهدتكم[.!]?$/,
]

/**
 * What to make of one window's words ([winSec] seconds of sound): 'loop' when what is left after the loops are cut is a small
 * share of what was said (the window is the recognizer stuck), 'fast' when more words came than anyone can say, 'stock' when the whole
 * window is one of the lines it makes up for silence. 'ok' otherwise.
 */
export function judge(words: Word[], winSec: number): Verdict {
  const toks = words.map((x) => norm(x.text)).filter((x) => x !== '')
  if (toks.length === 0) return 'ok'
  const joined = words.map((x) => x.text.trim()).join(' ').replace(/\s+/g, ' ').trim().toLowerCase()
  if (STOCK.some((r) => r.test(joined) || r.test(joined.replace(/[.!?,]+$/, '')))) return 'stock'
  const kept = collapseLoops(words).filter((x) => norm(x.text) !== '').length
  if (toks.length >= 8 && kept / toks.length < 0.6) return 'loop'
  // Few different words in many: a loop with small variations (a stuck recognizer rarely repeats to the letter).
  if (toks.length >= 12 && new Set(toks).size / toks.length < 0.25) return 'loop'
  if (winSec >= 5 && toks.length / winSec > MAX_RATE) return 'fast'
  return 'ok'
}

/** The words to keep from a window the recognizer gave: loops cut, a stock line or a stuck / impossible window dropped whole. */
export function guardWords(words: Word[], winSec: number): { words: Word[]; verdict: Verdict } {
  const v = judge(words, winSec)
  if (v === 'stock') return { words: [], verdict: v }
  const cut = collapseLoops(words)
  // A window that is mostly a loop even after the cut, or faster than speech, is not trusted.
  if (v === 'loop' || v === 'fast') {
    const toks = words.filter((x) => norm(x.text) !== '').length
    const left = cut.filter((x) => norm(x.text) !== '').length
    // Under a third of it survives the cut: the window was the loop. (A loop in the middle of real speech leaves most of it.)
    if (v === 'fast' || left < 3 || left / toks < 0.34 || judge(cut, winSec) !== 'ok') return { words: [], verdict: v }
  }
  return { words: cut, verdict: v }
}
