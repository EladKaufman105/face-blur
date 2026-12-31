// Translating the subtitles on the device, with the browser's own translator (Chrome and Edge on
// a computer: the Translator API, language packs downloaded once). No model of ours is small and
// good enough in Hebrew to run in a phone's browser, so where the browser has none, it's said so.
import { t } from '../i18n'
import { protectMask, restoreMask } from './maskguard'

export const LANG_NAMES: [string, string][] = [['he', 'עברית'], ['en', 'אנגלית'], ['ar', 'ערבית'], ['ru', 'רוסית']]

/** [v] when it is a language a translation may be asked into. */
export const targetLang = (v: unknown): string | undefined => (LANG_NAMES.some(([code]) => code === v) ? (v as string) : undefined)

/** A translation switched on with no language picked (as the app's templates say it): nothing is translated, and it is said.
 * No target at all is something else: the old automatic, of what an older version saved. */
export const NO_TARGET = 'none'
export const savedTargetOf = (v: unknown): string | undefined => (v === NO_TARGET ? NO_TARGET : targetLang(v))

/** Whether this browser translates on the device. */
export const canTranslate = () => typeof (globalThis as any).Translator !== 'undefined'

// Arabic or Persian (the app's SubLanguages.isPersianText: the same words and rule).
/** Letters Arabic does not have (it writes them only in borrowed words). ک and ی are not among them: many keyboards type Arabic with them. */
const PERSIAN_LETTERS = /[پچژگ\u200c]/
/** Common words of Persian that Arabic does not have (with ی and ک). */
const PERSIAN_WORDS = new Set(['را', 'است', 'برای', 'نیست', 'هست', 'خیلی', 'که', 'از', 'شما', 'خوب', 'باید', 'شده', 'شود', 'کنیم', 'کنید', 'آنها', 'اینجا', 'امروز', 'هستم', 'دیگر', 'دارد', 'چه', 'چون', 'اگر'])
/**
 * More common words of Persian, for text written without half spaces. Arabic (mostly its dialects, or without hamzas) has
 * words written the same, so one of them alone says nothing.
 */
const PERSIAN_LOOKALIKES = new Set(['در', 'به', 'این', 'آن', 'با', 'یک', 'می', 'ها', 'های', 'بود', 'کرد', 'هم', 'هر', 'تا', 'اما'])
/** Common words of Arabic that Persian does not have (with ی for ي and ى). */
const ARABIC_WORDS = new Set(['فی', 'علی', 'الی', 'إلی', 'هذا', 'هذه', 'ذلک', 'الذی', 'التی', 'انا', 'أنا', 'انت', 'أنت', 'هو', 'هی', 'مع', 'عن', 'لکن', 'کیف', 'مرحبا', 'شکرا', 'نعم'])

/**
 * Whether the Arabic-script words of [text] are Persian: a clear share of them carries Persian evidence and more than carry
 * Arabic evidence. One borrowed word with گ or پ in Arabic does not make it Persian, and neither does one word Arabic also has.
 */
export function isPersianText(text: string): boolean {
  let total = 0, persian = 0, arabic = 0, sure = false
  const lookalikes = new Set<string>()
  for (const m of text.replace(/[\u064b-\u065f\u0670\u0640]/g, '').match(/[\u0620-\u064a\u066e-\u06d3\u200c]+/g) ?? []) {
    const w = m.replace(/^\u200c+|\u200c+$/g, '')
    if (!w) continue
    total++
    const n = w.replace(/[\u064a\u0649]/g, '\u06cc').replace(/\u0643/g, '\u06a9')
    // ة, أ and إ, and the article.
    if (/[\u0629\u0623\u0625]/.test(w) || ARABIC_WORDS.has(n) || (w.length > 3 && (w.startsWith('ال') || w.startsWith('وال')) && w !== 'الان')) arabic++
    else if (PERSIAN_LETTERS.test(w) || PERSIAN_WORDS.has(n)) { persian++; sure = true }
    else if (PERSIAN_LOOKALIKES.has(n)) { persian++; lookalikes.add(n) }
  }
  return persian > arabic && persian * 10 >= total && (persian >= 2 || persian * 2 >= total) && (sure || lookalikes.size >= 2)
}

/**
 * The language of [text], from its letters (Russian when most of them are Cyrillic, else Hebrew, Persian, Arabic, else
 * English). Persian isn't offered: it is told apart so that it is never translated as Arabic (see [translatableFrom]).
 */
export function guessLang(text: string): string {
  const cyrillic = text.match(/[\u0400-\u0481\u048a-\u052f]/g)?.length ?? 0
  if (cyrillic && cyrillic >= (text.match(/[A-Za-z\u05d0-\u05ea\u0620-\u064a\u0671-\u06d3]/g)?.length ?? 0)) return 'ru'
  if (/[֐-׿]/.test(text)) return 'he'
  if (/[؀-ۿ]/.test(text)) return isPersianText(text) ? 'fa' : 'ar'
  return 'en'
}

/** Whether subtitles in [from] may be translated: not Persian, which older versions of the app made. */
export const translatableFrom = (from: string) => from !== 'fa'

/** [p], or an AbortError as soon as [signal] aborts (a stuck call must not hold a cancel). */
function abortable<T>(p: Promise<T>, signal?: AbortSignal): Promise<T> {
  if (!signal) return p
  if (signal.aborted) return Promise.reject(new DOMException('aborted', 'AbortError'))
  return new Promise<T>((resolve, reject) => {
    const stop = () => reject(new DOMException('aborted', 'AbortError'))
    signal.addEventListener('abort', stop, { once: true })
    p.then(resolve, reject).finally(() => signal.removeEventListener('abort', stop))
  })
}

/**
 * [texts] from [from] to [to]. Must start from a tap (the browser may download a language pack).
 * [onProgress]: what it's doing and how far (0..1).
 */
export async function translateAll(texts: string[], from: string, to: string, onProgress: (stage: 'download' | 'translate', p: number) => void, signal?: AbortSignal): Promise<string[]> {
  const T = (globalThis as any).Translator
  if (!T) throw new Error('unsupported')
  const options = { sourceLanguage: from, targetLanguage: to }
  if ((await T.availability(options)) === 'unavailable') throw new Error('unavailable')
  const tr = await T.create({
    ...options,
    ...(signal ? { signal } : {}),
    monitor(m: EventTarget) {
      m.addEventListener('downloadprogress', (e: any) => onProgress('download', e.loaded ?? 0))
    },
  })
  const out: string[] = []
  try {
    for (let i = 0; i < texts.length; i++) {
      if (signal?.aborted) throw new DOMException('aborted', 'AbortError')
      out.push(texts[i].trim() ? restoreMask(texts[i], await abortable(Promise.resolve<string>(tr.translate(protectMask(texts[i]), signal ? { signal } : undefined)), signal)) : '')
      onProgress('translate', (i + 1) / texts.length)
    }
  } finally {
    tr.destroy?.()
  }
  return out
}

// ------------------------------------------------------------------ a template's translation

/** Whisper's names of the spoken languages, as the translator's codes. */
const SPOKEN_CODE: Record<string, string> = { hebrew: 'he', english: 'en', arabic: 'ar', russian: 'ru' }

/** How long a template's translation waits for the browser to say whether it translates. */
const AVAILABILITY_WAIT_MS = 20000

/** The app's old "automatic" target: English, and English speech to Hebrew. Templates saved with it (no language of their own)
 * keep it, and it is where a translation made again goes when the document says nothing. */
export const autoTarget = (from: string) => (from === 'en' ? 'he' : 'en')

/**
 * Gets the translator ready while a tap still counts (the browser downloads a language pack only
 * on a tap): what automatic processing will translate later, from [spoken] (Whisper's name; null:
 * not known yet, nothing is done). Never throws.
 */
export function prepareTranslation(s: { createSubs: boolean; translate: boolean; translateTo?: string; language: string | null }) {
  const from = s.language ? SPOKEN_CODE[s.language] : undefined
  const T = (globalThis as any).Translator
  if (!s.createSubs || !s.translate || s.translateTo === NO_TARGET || !from || !T) return
  const to = s.translateTo || autoTarget(from)
  if (to === from) return
  try {
    Promise.resolve(T.create({ sourceLanguage: from, targetLanguage: to })).then((tr: any) => tr?.destroy?.(), () => {})
  } catch {}
}

/**
 * [cues] with their translations (a template's processing, no screen): from [spoken] (Whisper's
 * name; null: from the text's letters) to [target] (none: [autoTarget]). Each is translated from the text it shows
 * (no word is bleeped yet). Throws as [translateAll]; [translateNote] says why in a line.
 */
export async function translateCues<C extends { text: string; tr?: string; trs?: string }>(cues: C[], spoken: string | null, onProgress: (stage: 'download' | 'translate', p: number) => void, signal?: AbortSignal, target?: string): Promise<C[]> {
  const from = (spoken && SPOKEN_CODE[spoken]) || guessLang(cues.map((c) => c.text).join(' '))
  if (target === NO_TARGET) throw new Error('none')
  // With no screen to cancel from, a translator that never answers (seen in a headless browser) must not hold the video.
  const T = (globalThis as any).Translator
  if (!T) throw new Error('unsupported')
  if (!translatableFrom(from)) throw new Error('unavailable')
  const to = target || autoTarget(from)
  if (to === from) throw new Error('same')
  let timer = 0
  const known = await abortable(Promise.race([
    Promise.resolve(T.availability({ sourceLanguage: from, targetLanguage: to })),
    new Promise((r) => { timer = setTimeout(() => r('timeout'), AVAILABILITY_WAIT_MS) as unknown as number }),
  ]), signal).finally(() => clearTimeout(timer))
  if (known === 'timeout') throw new Error('timeout')
  const out = await translateAll(cues.map((c) => c.text), from, to, onProgress, signal)
  return cues.map((c, k) => ({ ...c, tr: out[k], trs: c.text }))
}

/** Why a template's translation was not made, as a note on the video. */
export function translateNote(e: unknown, lines = 0): string {
  const m = String((e as Error)?.message ?? e)
  if (m === 'none') return t('לא נבחרה שפת תרגום')
  if (m === 'same') return t('נוצרו %d כתוביות, בלי תרגום: צריך לבחור שפה אחרת משפת הדיבור.', lines)
  if (m === 'unsupported') return t('התרגום לא נוצר: הדפדפן הזה לא מתרגם על המכשיר (כרום ואדג׳ במחשב כן). הכתוביות נשארו בשפת הדיבור.')
  if (m === 'unavailable') return t('התרגום לא נוצר: הדפדפן לא מתרגם בין השפות האלה. הכתוביות נשארו בשפת הדיבור.')
  if ((e as Error)?.name === 'NotAllowedError') return t('התרגום לא נוצר: חבילת השפה עוד לא הורדה. אפשר לתרגם פעם אחת בעורך כדי להוריד אותה, ואז התרגום יעבוד גם כאן.')
  return t('התרגום לא הצליח, והכתוביות נשארו בשפת הדיבור.')
}
