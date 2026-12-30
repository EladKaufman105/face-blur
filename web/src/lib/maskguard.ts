// The stars of a bleeped word don't come through a translator: it may drop them, at times with the words around them, or change
// their number. "XXXX" is kept as it is (tried with the app's engine in he, en, ar and ru), so the mask goes as that and comes back
// as stars. The app's subs/MaskGuard.kt, rule for rule.
const MASK = '****'
const STAND_IN = 'XXXX'
/** What a translator may make of it: in Latin or Cyrillic letters, or as stars or crosses again. */
const BACK = /[Xx\u0425\u0445]{3,}|\*{2,}|\u00d7{3,}/g

export const protectMask = (text: string) => text.split(MASK).join(STAND_IN)
/** [translated] of [source]: stars again where the source had them. */
export const restoreMask = (source: string, translated: string) => (source.includes(MASK) ? translated.replace(BACK, MASK) : translated)
