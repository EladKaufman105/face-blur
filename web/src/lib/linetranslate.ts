// "Translate" for one subtitle (after its text was edited by hand): what is sent, into what, and whether it is offered.
import { canTranslate, guessLang } from './translate'
import { savedTarget } from './translatepref'
import { maskCue, saysBleeped, trVisible, approved, approvalStamp, type Cue, type Orphans, type Word } from './subtitles'

export type LineCtx = { cues: Cue[]; words: Word[]; bleeped: Set<number>; maskOn: boolean; orphans?: Orphans }

/** What goes to the translator: the text as the video shows it, so a bleeped word never gets there. */
export const lineSource = (c: Cue, x: LineCtx) => (x.maskOn ? maskCue(c, x.words, x.bleeped, x.orphans) : c.text)

/** Persian is never translated (older versions of the app made it): as the whole document reads, or the line alone. */
export function lineIsPersian(c: Cue, cues: Cue[], whole = () => guessLang(cues.map((q) => q.text).join(' '))): boolean {
  const own = guessLang(c.text)
  return own === 'fa' || (own === 'ar' && whole() === 'fa')
}

/**
 * The language the video's translations are in: the one most of the other subtitles' translations are written in (those
 * of the same spoken language first, then the rest, then this one's own), never the line's own language. With none to
 * go by, the one the person picked ([pick]); with none picked, none (null): the person is asked.
 */
export function lineTarget(c: Cue, cues: Cue[], pick: string | null = savedTarget()): string | null {
  const from = guessLang(c.text)
  const preferred = pick && pick !== from ? pick : null
  const lang = (q: Cue) => { const l = guessLang(q.tr ?? ''); return l === 'fa' ? 'ar' : l }
  const others = cues.filter((q) => q.id !== c.id && q.tr?.trim())
  for (const set of [others.filter((q) => guessLang(q.text) === from), others, c.tr?.trim() ? [c] : []]) {
    const n = new Map<string, number>()
    for (const q of set) { const l = lang(q); if (l !== from) n.set(l, (n.get(l) ?? 0) + 1) }
    if (n.size === 0) continue
    const most = Math.max(...n.values())
    return preferred && n.get(preferred) === most ? preferred : [...n].find(([, k]) => k === most)![0]
  }
  return preferred
}

/** Whether "Translate" has something to do for [c]: no translation, or one not made from exactly what shows now. */
export function lineOffered(c: Cue, x: LineCtx): boolean {
  if (!canTranslate() || !c.text.trim() || lineIsPersian(c, x.cues)) return false
  return !c.tr?.trim() || c.trs !== lineSource(c, x)
}

/**
 * [cues] with the translation [out] of [source] put on subtitle [id], or null when it must be dropped: the subtitle is
 * gone, or what it shows ([source]) or its translation ([was]) changed while the translator worked.
 */
export function lineResult(id: number, source: string, was: string, out: string, x: LineCtx): Cue[] | null {
  const c = x.cues.find((q) => q.id === id)
  if (!c || !out.trim() || (c.tr ?? '') !== was || lineSource(c, x) !== source) return null
  return x.cues.map((q) => (q.id === id ? { ...q, tr: out, trs: source, trm: undefined, ok: undefined, pend: undefined, kept: undefined } : q))
}

/** Why a translation is hidden in the video, and whether it can be approved. 'unknown': a bleep covers a word that isn't known. */
export type HiddenKind = 'ask' | 'says' | 'ask-persian' | 'says-persian' | 'ask-none' | 'says-none' | 'unknown' | 'unknown-persian' | 'unknown-none' | 'translating'
export const canApprove = (k: HiddenKind) => k.startsWith('ask')

/** Whether [c]'s translation, or the check of it, is on its way after a change of the bleeps. */
export const onItsWay = (c: Cue, x: LineCtx) => !!c.pend && x.maskOn && canTranslate()

export function hiddenKind(c: Cue, x: LineCtx): HiddenKind | null {
  if (!x.maskOn || !c.tr?.trim() || trVisible(c, lineSource(c, x), x.bleeped.size > 0, approved(c, x.words, x.bleeped, x.orphans, x.cues))) return null
  if (onItsWay(c, x)) return 'translating'
  const says = saysBleeped(c.tr, x.words, x.bleeped) ? 'says' : approvalStamp(c, x.words, x.bleeped, x.orphans, x.cues) ? 'ask' : 'unknown'
  return lineIsPersian(c, x.cues) ? `${says}-persian` : canTranslate() ? says : `${says}-none`
}
