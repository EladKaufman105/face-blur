// Whether a translation mentions a bleeped word under another name: the check of a translation that showed before a bleep and was
// not made from the masked text (see retranslate.ts). The words to look for are the bleeped words translated on their own, and those
// that went from a translation when it was made again without them ([lostWords]). The app's subs/KnownWords.kt, rule for rule.
const SEPARATORS = /[\s\-\u05be/\\,.;:!?\u2026"\u201c\u201d\u201e\u00ab\u00bb()[\]{}]+/
const POSSESSIVE = /['\u2019](?:s|S)?(?=[^\p{L}\p{N}]*$)/u
const MARKS = /\p{Mn}+|[\u200b-\u200f\u2060\ufeff\u0640]/gu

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
  [...token.replace(POSSESSIVE, '').normalize('NFD').replace(MARKS, '').normalize('NFC')].filter((c) => /[\p{L}\p{N}]/u.test(c)).join('').toLowerCase().replace(/\u0451/g, '\u0435')

type W = { raw: string; folded: string }
const words = (text: string): W[] => text.split(SEPARATORS).map((raw) => ({ raw, folded: fold(raw) })).filter((w) => w.folded)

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

/** A capitalized Latin name by its consonants: "Danny" and "Dani" are one name. */
function skeleton(w: W): string | null {
  const first = w.raw.match(/\p{L}/u)?.[0]
  if (!first || first === first.toLowerCase() || w.folded.length < 3 || !/^[a-z]+$/.test(w.folded)) return null
  let s = w.folded[0]
  for (const c of w.folded.slice(1)) if (!'aeiouy'.includes(c) && c !== s[s.length - 1]) s += c
  return s.length >= 2 ? s : null
}

function same(a: W, b: W): boolean {
  const x = forms(a.folded), y = forms(b.folded)
  // By stem for words of 4 letters and more (either may be the longer form), exactly for shorter ones.
  if (x.some((p) => y.some((q) => p === q || (q.length >= 4 && p.startsWith(q)) || (p.length >= 4 && q.startsWith(p))))) return true
  const s = skeleton(a)
  return s !== null && s === skeleton(b)
}

/** The words of [translations] worth looking for (function words left out, unless there is nothing else). */
export function knownOf(translations: string[]): string[] {
  return translations.flatMap((t) => {
    const all = words(t)
    const kept = all.filter((w) => !STOP.has(w.folded))
    return (kept.length ? kept : all).map((w) => w.raw)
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
  return look.length > 0 && words(translation).some((t) => look.some((l) => same(t, l)))
}
