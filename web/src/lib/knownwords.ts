// Whether a translation mentions a bleeped word under another name: the check of a translation that showed before a bleep and was
// not made from the masked text (see retranslate.ts). The words to look for are the bleeped words translated on their own, and those
// that went from a translation when it was made again without them ([lostWords]). The app's subs/KnownWords.kt, rule for rule.
// A false alarm only brings the approve button back; a miss shows a bleeped word. So it is strict.
/** Everything that is no letter, mark or digit ends a word, but an apostrophe or gershayim (they are written inside one). */
const SEPARATORS = /[^\p{L}\p{M}\p{N}'\u2019"\u05f4\u05f3\u200b-\u200f\u2060\ufeff\u0640]+/u
const QUOTES = /['\u2019"\u05f4\u05f3]+/
/** A hyphen or a maqaf inside a word: the word is also looked for joined. */
const HYPHEN = /(?<=\p{L})[\-\u05be\u2010\u2011](?=\p{L})/gu
const CONTRACTION = /(?:['\u2019](?:s|ll|re|ve|d|m)|n['\u2019]t)(?=[^\p{L}\p{N}]*$)/iu
const MARKS = /\p{Mn}+|[\u200b-\u200f\u2060\ufeff\u0640]/gu
/** Letters written in two ways: Arabic alef, alef maqsura and teh marbuta (ta before a suffix), Hebrew final letters, ё. */
const SAME_LETTER: Record<string, string> = { '\u0623': '\u0627', '\u0625': '\u0627', '\u0622': '\u0627', '\u0671': '\u0627', '\u0649': '\u064a', '\u0629': '\u062a', 'ך': 'כ', 'ם': 'מ', 'ן': 'נ', 'ף': 'פ', 'ץ': 'צ', 'ё': 'е' }
/** Arabic-Indic and Persian digits as 0 to 9. */
const ascii = (s: string) => s.replace(/[\u0660-\u0669\u06f0-\u06f9]/g, (d) => String(d.charCodeAt(0) & 0xf))
/** A number, its digits apart by spaces, hyphens, dots, brackets or slashes. */
const NUMBER = /[0-9](?:[\s\-.()/\u05be\u2010-\u2015]*[0-9])*/g
export const numbersOf = (text: string) => (ascii(text).match(NUMBER) ?? []).map((n) => n.replace(/[^0-9]/g, ''))

/** Function words: they go and come with any rephrasing, so a lost one says nothing. */
const STOP = new Set((
  'a an the of to in on at for and or but with from by is are was were be been being am i you he she it we they me him her us them ' +
  'my your his its our their this that these those will would can could shall should may might must do does did have has had not no so as ' +
  'if than then there here what who how when where why ' +
  'של את על אל עם או גם כי לא כן זה זאת הוא היא הם הן אני אתה אנחנו לו לה לי לך מה מי איך איפה למה כבר רק עוד היה היו יהיה ' +
  'في من على إلى الى عن مع هذا هذه ذلك هو هي أن إن ان لا ما و أو او ثم قد كان ' +
  'и в на с к у о по за из от до не что это он она они я ты мы вы как где когда уже еще был была будет а но или же ли бы'
).split(' '))

const fold = (token: string) =>
  [...ascii(token).replace(CONTRACTION, '').normalize('NFD').replace(MARKS, '').normalize('NFC').toLowerCase()]
    .filter((c) => /[\p{L}\p{N}]/u.test(c)).map((c) => SAME_LETTER[c] ?? c).join('')

type W = { raw: string; folded: string }
const word = (raw: string): W => ({ raw, folded: fold(raw) })
const words = (text: string): W[] => text.split(SEPARATORS).map(word).filter((w) => w.folded)

/** Every way a word of [text] may be read: as written, its parts around a quote, and joined over a hyphen. */
function readings(text: string): W[] {
  const tokens = [...text.split(SEPARATORS), ...text.replace(HYPHEN, '').split(SEPARATORS)]
  const out = tokens.flatMap((t) => [t, ...(QUOTES.test(t) ? t.split(QUOTES).filter((p) => p.length >= 2) : [])])
  return out.map(word).filter((w) => w.folded)
}

/** [w] and what it is without the prefixes Hebrew and Arabic write onto a word. */
function forms(w: string): string[] {
  const out = [w]
  if (/^[\u05d0-\u05ea]/.test(w)) {
    for (let k = 0; k < 3 && k < w.length - 2 && 'והבלמשכ'.includes(w[k]);) out.push(w.slice(++k))
  } else if (/^[\u0621-\u064a]/.test(w)) {
    for (const p of ['وال', 'بال', 'كال', 'فال', 'ال', 'لل', 'و', 'ف', 'ب', 'ل', 'ك']) if (w.startsWith(p) && w.length - p.length >= 2) out.push(w.slice(p.length))
  }
  return out
}

/** Endings by script (as folded): a word without one is its stem. */
const ENDINGS: [RegExp, string[]][] = [
  [/^[a-z]/, ['s', 'es', 'ies', 'y', 'ed', 'ing', 'e']],
  [/^[\u0430-\u044f]/, ['а', 'я', 'у', 'ю', 'е', 'и', 'ы', 'о', 'ь', 'й', 'ой', 'ей', 'ом', 'ем', 'ов', 'ев', 'ам', 'ям', 'ах', 'ях', 'ами', 'ями', 'ий', 'ый', 'ая', 'ого', 'его']],
  [/^[\u05d0-\u05ea]/, ['ה', 'ת', 'י', 'כ', 'ות', 'ימ', 'ינ']],
  [/^[\u0621-\u064a]/, ['ت', 'ه', 'ك', 'ي', 'ات', 'ون', 'ين', 'ان', 'ها', 'هم', 'نا', 'تنا', 'ته', 'تها']],
]
/** [w], what it is without an ending (two letters stay), and each with its doubled letters single. */
function stems(w: string): Set<string> {
  const out = [w]
  for (const e of ENDINGS.find(([script]) => script.test(w))?.[1] ?? []) if (w.endsWith(e) && w.length - e.length >= 2) out.push(w.slice(0, -e.length))
  return new Set([...out, ...out.map((s) => s.replace(/(\p{L})\1+/gu, '$1'))])
}

/**
 * Words of 3 letters and more are one when, with or without their prefixes, they share a stem or start alike (3 letters, or all
 * but the last 2 of the shorter one). Shorter words: exactly.
 */
function alike(p: string, q: string): boolean {
  if (p === q) return true
  if (p.length < 3 || q.length < 3) return false
  let n = 0
  while (n < p.length && p[n] === q[n]) n++
  // (An English ending is short: "cat" is not "category". Hebrew, Arabic and Russian endings can be long.)
  if (n >= Math.max(3, Math.min(p.length, q.length) - 2) && (!/^[a-z]/.test(p) || Math.max(p.length, q.length) - n <= 4)) return true
  const other = stems(q)
  return [...stems(p)].some((s) => s.length >= 2 && other.has(s))
}

/** A capitalized Latin name by its consonants: "Danny" and "Dani" are one name. */
function skeleton(w: W): string | null {
  const first = w.raw.match(/\p{L}/u)?.[0]
  if (!first || first === first.toLowerCase() || w.folded.length < 3 || !/^[a-z]+$/.test(w.folded)) return null
  let s = w.folded[0]
  for (const c of w.folded.slice(1)) if (!'aeiouy'.includes(c) && c !== s[s.length - 1]) s += c
  return s.length >= 2 ? s : null
}

function same(a: W, b: W): boolean {
  // A function word of a sentence is no other form of a name: only itself.
  if (STOP.has(a.folded)) return a.folded === b.folded
  const y = forms(b.folded)
  if (forms(a.folded).some((p) => y.some((q) => alike(p, q)))) return true
  const s = skeleton(a)
  return s !== null && s === skeleton(b)
}

/** The words of [translations] worth looking for (function words left out, unless there is nothing else). */
export function knownOf(translations: string[]): string[] {
  return translations.flatMap((t) => {
    const all = words(t)
    const kept = all.filter((w) => !STOP.has(w.folded))
    // A number too, as one: "050-1234567".
    return [...(kept.length ? kept : all).map((w) => w.raw), ...numbersOf(t)]
  })
}

/** The words of [before] that [after] no longer has. */
export function lostWords(before: string, after: string): string[] {
  const left = new Map<string, number>()
  for (const w of words(after)) left.set(w.folded, (left.get(w.folded) ?? 0) + 1)
  return words(before).filter((w) => {
    const n = left.get(w.folded) ?? 0
    if (n > 0) left.set(w.folded, n - 1)
    return n === 0 && !STOP.has(w.folded)
  }).map((w) => w.raw)
}

/** Whether [translation] has one of the [known] words. */
export function mentions(translation: string, known: string[]): boolean {
  const look = known.flatMap(words)
  // Numbers by their digits, however they are written apart (3 digits and more also inside a longer number).
  const numbers = numbersOf(translation)
  if (known.filter((k) => /^[0-9]+$/.test(ascii(k))).map(ascii).some((d) => numbers.some((n) => n === d || (d.length >= 3 && n.includes(d))))) return true
  return look.length > 0 && readings(translation).some((t) => look.some((l) => same(t, l)))
}

const SCRIPTS: Record<string, RegExp> = { he: /[\u0590-\u05ff]/, ar: /[\u0600-\u06ff\u0750-\u077f]/, ru: /[\u0400-\u04ff]/, en: /\p{Script=Latin}/u }

/**
 * Whether [answer] can be taken for the translation of the word [source] into [to]: it has letters, all of them of that
 * language's script, and it is not the word as it was. If not, the check has not passed.
 */
export function usableAnswer(answer: string, source: string, to: string): boolean {
  const letters = answer.match(/\p{L}/gu) ?? []
  return letters.length > 0 && letters.every((c) => !!SCRIPTS[to]?.test(c)) && fold(answer) !== fold(source)
}
