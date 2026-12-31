// The translations when the bleeps change: one that showed is brought back or, where the subtitle's own masked text changed, made
// again from it; anything else not made from exactly the text shown waits for the person's approval, hidden. The app's
// EditModel.afterBleeps, autoWork and arrived, rule for rule
// (here a subtitle is its own sentence). ui/useRetranslate.ts runs the translator.
import { approved, maskCue, maskWarning, trVisible, type Cue, type Orphans, type Word } from './subtitles'
import { lineIsPersian } from './linetranslate'
import { guessLang } from './translate'

export type BleepCtx = { words: Word[]; bleeped: Set<number>; orphans?: Orphans }

const KEPT_MAX = 8
const source = (c: Cue, x: BleepCtx) => maskCue(c, x.words, x.bleeped, x.orphans)

/** Whether [c]'s translation shows in the video with the words masked. */
export const showsTr = (c: Cue, x: BleepCtx, cues: Cue[]) => trVisible(c, source(c, x), x.bleeped.size > 0, approved(c, x.words, x.bleeped, x.orphans, cues))

/** How many translations typed by hand showed in [cues] and are hidden in [next], with nothing on the way (both as [afterBleeps] has them). */
export function typedHidden(cues: Cue[], next: Cue[], before: BleepCtx, after: BleepCtx): number {
  const by = new Map(next.map((c) => [c.id, c]))
  const shown = cues.filter((c) => !!c.tr?.trim() && !c.trs && !c.trm && !by.get(c.id)?.pend && showsTr(c, before, cues))
  return shown.filter((c) => !showsTr(by.get(c.id)!, after, next)).length
}

/** [cues] after the bleeps changed from [before] to [after] ([engine]: something here can translate). */
export function afterBleeps(cues: Cue[], before: BleepCtx, after: BleepCtx, engine: boolean): Cue[] {
  // All of "before" first, then all of "after": what is worked out once per set of bleeps isn't worked out again for every subtitle.
  const old = cues.map((c) => (c.tr?.trim() ? { shown: !c.pend && showsTr(c, before, cues), was: source(c, before) } : null))
  // The whole document's language, read once however many lines are queued.
  let doc: ReturnType<typeof guessLang> | undefined
  const whole = () => (doc ??= guessLang(cues.map((q) => q.text).join(' ')))
  return cues.map((c, i) => {
    const o = old[i]
    if (!o || !c.tr) return c
    const { shown, was } = o
    const now = source(c, after)
    const kept = shown ? [...(c.kept ?? []).filter((k) => k.src !== was), { src: was, tr: c.tr, trs: c.trs, trm: c.trm, ok: c.ok }].slice(-KEPT_MAX) : c.kept
    const with_ = kept === c.kept ? c : { ...c, kept }
    const stale = !now.includes('****') && c.tr.includes('**') && (!!c.trs?.includes('****') || was.includes('****'))
    const outdated = stale || (!!c.trs?.includes('****') && c.trs !== now)
    if (!outdated && showsTr(with_, after, cues)) return { ...with_, pend: undefined }
    // What a person wrote stays theirs: nothing kept from before takes its place. After an un-bleep it is asked about; else it is
    // made again from the masked text, which is said.
    const byHand = !c.trs && !c.trm
    const mine = byHand && !c.pend && !c.tr.includes('**') && onlyUnmasked(was, now)
    // Only when the subtitle's text is another one now: with the same text what is there stays (a correction typed since).
    const prior = now !== was || stale ? [...(kept ?? [])].reverse().find((k) => k.src === now) : undefined
    // Nor does one that was made from an older text and would be hidden: it is made again instead.
    const back = prior && (!byHand || prior.tr === c.tr) && (!after.bleeped.size || !prior.trs || prior.trs === now) ? prior : undefined
    // An approval does not come back with it: it is asked again.
    if (back) return { ...with_, tr: back.tr, trs: back.trs, trm: back.trm, ok: undefined, pend: undefined }
    // Hidden before the change too: it stays as it was.
    if (!shown && !c.pend && !stale) return with_
    // Made again only when this subtitle's own text is another one now (or it waited already), or when it showed and is the
    // translator's from an older text (the words were corrected since): what a person wrote on another line stays, hidden until
    // they approve it. Persian is never sent to the translator.
    const older = shown && !!c.trs && c.trs !== now
    const again = !mine && (now !== was || stale || older || !!c.pend)
    return { ...with_, pend: again && engine && !!c.text.trim() && !lineIsPersian(c, cues, whole) ? 'translate' : undefined }
  })
}

/** Whether [now] is [was] with some of its masked words said again, and nothing else masked or changed. */
function onlyUnmasked(was: string, now: string): boolean {
  if (now.split('****').length >= was.split('****').length) return false
  const m = new RegExp('^' + was.split('****').map(literal).join('([\\s\\S]*?)') + '$').exec(now)
  return !!m && m.slice(1).every((part) => !part.includes('****'))
}
const literal = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')

/** What waits to be written out, and what it was confirmed with: see [worseThan]. */
export type MaskGate = { warned: string[]; shown: number[] }

/** What of the video may show a bleeped word now: the subtitles the warning is about, and, with hiding off, the bleeped words. */
export const maskGate = (cues: Cue[], x: BleepCtx, maskOn: boolean): MaskGate => ({
  warned: maskOn ? cues.filter((c) => maskWarning(c, x.words, x.bleeped, x.orphans)).map((c) => c.id + '\n' + c.text) : [],
  shown: maskOn ? [] : [...x.bleeped],
})

/** Whether [now] may show more than what [confirmed] was asked about: then it is asked again, and nothing is written. */
export const worseThan = (now: MaskGate, confirmed: MaskGate) =>
  now.warned.some((w) => !confirmed.warned.includes(w)) || now.shown.some((k) => !confirmed.shown.includes(k))

/** A subtitle to translate again from [source] (masked); [byHand]: a person wrote the translation it had. */
export type AutoItem = { id: number; source: string; was: string; byHand: boolean }
/** What waits to be translated again. */
export function autoWork(cues: Cue[], x: BleepCtx): AutoItem[] {
  return cues.filter((c) => c.pend === 'translate').map((c) => ({ id: c.id, source: source(c, x), was: c.tr ?? '', byHand: !!c.tr?.trim() && !c.trs && !c.trm }))
}

/** [cues] with [out] for [item] (empty: there is none), or null when the subtitle no longer waits for exactly it. */
export function arrived(cues: Cue[], item: AutoItem, out: string, x: BleepCtx): Cue[] | null {
  const c = cues.find((q) => q.id === item.id)
  if (!c || c.pend !== 'translate' || (c.tr ?? '') !== item.was || source(c, x) !== item.source) return null
  return cues.map((q) => (q.id !== item.id ? q : out.trim() ? { ...q, tr: out, trs: item.source, trm: undefined, ok: undefined, pend: undefined } : { ...q, pend: undefined }))
}

/** Gives up on what waits for [ids]: the translations stay hidden, as without this. */
export const stopWaiting = (cues: Cue[], ids: Set<number>) => (cues.some((c) => c.pend && ids.has(c.id)) ? cues.map((c) => (ids.has(c.id) ? { ...c, pend: undefined } : c)) : cues)
