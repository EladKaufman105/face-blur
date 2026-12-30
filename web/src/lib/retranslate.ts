// The translations when the bleeps change: one that showed does not simply go. It is brought back, made again from the masked
// text, or checked, and until then it is hidden. The app's EditModel.afterBleeps, autoWork, arrived and checked, rule for rule
// (here a subtitle is its own sentence). ui/useRetranslate.ts runs the translator.
import { AUTO, approvalStamp, approved, maskCue, maskWarning, saysBleeped, trVisible, withCovered, type Cue, type Orphans, type Word } from './subtitles'
import { lostWords } from './knownwords'
import { translatableFrom, guessLang } from './translate'

export type BleepCtx = { words: Word[]; bleeped: Set<number>; orphans?: Orphans }

const KEPT_MAX = 8
const source = (c: Cue, x: BleepCtx) => maskCue(c, x.words, x.bleeped, x.orphans)

/** Whether [c]'s translation shows in the video with the words masked. */
export const showsTr = (c: Cue, x: BleepCtx, cues: Cue[]) => trVisible(c, source(c, x), x.bleeped.size > 0, approved(c, x.words, x.bleeped, x.orphans, cues))

/** [cues] after the bleeps changed from [before] to [after] ([engine]: something here can translate). */
export function afterBleeps(cues: Cue[], before: BleepCtx, after: BleepCtx, engine: boolean): Cue[] {
  return cues.map((c) => {
    if (!c.tr?.trim()) return c
    const shown = !c.pend && showsTr(c, before, cues)
    const was = source(c, before), now = source(c, after)
    const kept = shown ? [...(c.kept ?? []).filter((k) => k.src !== was), { src: was, tr: c.tr, trs: c.trs, trm: c.trm, ok: c.ok }].slice(-KEPT_MAX) : c.kept
    const with_ = kept === c.kept ? c : { ...c, kept }
    const stale = !now.includes('****') && c.tr.includes('**') && (!!c.trs?.includes('****') || was.includes('****'))
    const outdated = stale || (!!c.trs?.includes('****') && c.trs !== now)
    if (!outdated && showsTr(with_, after, cues)) return { ...with_, pend: undefined }
    // What a person wrote stays theirs: nothing kept from before takes its place. After an un-bleep it is only checked (or
    // asked about); else it is made again from the masked text, which is said.
    const byHand = !c.trs && !c.trm
    const mine = byHand && !c.pend && !c.tr.includes('**') && onlyUnmasked(was, now)
    // Only when the subtitle's text is another one now: with the same text what is there stays (a correction typed since).
    const prior = now !== was || stale ? [...(kept ?? [])].reverse().find((k) => k.src === now) : undefined
    const back = prior && (!byHand || prior.tr === c.tr) ? prior : undefined
    if (back) {
      // An approval does not come back with it: what was approved is checked (or asked about) again.
      const q: Cue = { ...with_, tr: back.tr, trs: back.trs, trm: back.trm, ok: undefined, pend: undefined }
      return showsTr(q, after, cues) || !engine ? q : { ...q, pend: 'check' }
    }
    // Hidden before the change too: it stays as it was.
    if (!shown && !c.pend && !stale) return with_
    const can = engine && !!c.text.trim() && translatableFrom(guessLang(c.text))
    return { ...with_, pend: !can ? undefined : !mine && (now !== was || stale || c.pend === 'translate') ? 'translate' : 'check' }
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
/** A translation to check, as it was with [state] (see [approvalStamp]). */
export type AutoCheck = { id: number; translation: string; state: string }

/** What waits: what to translate again, and what to check (those waiting, and those a check passed: more may be known now). */
export function autoWork(cues: Cue[], x: BleepCtx): { translate: AutoItem[]; check: AutoCheck[] } {
  const translate: AutoItem[] = [], check: AutoCheck[] = []
  for (const c of cues) {
    if (c.pend === 'translate') translate.push({ id: c.id, source: source(c, x), was: c.tr ?? '', byHand: !!c.tr?.trim() && !c.trs && !c.trm })
    else if (c.tr?.trim() && (c.pend === 'check' || (x.bleeped.size > 0 && c.ok?.startsWith(AUTO)))) check.push({ id: c.id, translation: c.tr, state: approvalStamp(c, x.words, x.bleeped, x.orphans, cues) })
  }
  return { translate, check }
}

/** [cues] with [out] for [item] (empty: there is none), or null when the subtitle no longer waits for exactly it. */
export function arrived(cues: Cue[], item: AutoItem, out: string, x: BleepCtx): Cue[] | null {
  const c = cues.find((q) => q.id === item.id)
  if (!c || c.pend !== 'translate' || (c.tr ?? '') !== item.was || source(c, x) !== item.source) return null
  return cues.map((q) => (q.id !== item.id ? q : out.trim() ? { ...q, tr: out, trs: item.source, trm: undefined, ok: undefined, pend: undefined } : { ...q, pend: undefined }))
}

/** [cues] after the check of [item]: a pass is recorded like an approval, marked automatic; else the translation stays hidden. */
export function checked(cues: Cue[], item: AutoCheck, passed: boolean, x: BleepCtx): Cue[] | null {
  const c = cues.find((q) => q.id === item.id)
  if (!c || !(c.pend === 'check' || c.ok?.startsWith(AUTO)) || c.tr !== item.translation || approvalStamp(c, x.words, x.bleeped, x.orphans, cues) !== item.state) return null
  const automatic = !!c.ok?.startsWith(AUTO)
  let q: Cue = { ...c, pend: undefined }
  if (!passed) { if (automatic) q = { ...q, ok: undefined } }
  else if (c.pend === 'check' && item.state && !saysBleeped(c.tr ?? '', x.words, x.bleeped) && !showsTr(q, x, cues)) q = { ...q, ok: AUTO + item.state }
  if (q.pend === c.pend && q.ok === c.ok) return null
  return cues.map((o) => (o.id === item.id ? q : o))
}

/** Gives up on what waits for [ids]: the translations stay hidden, as without this. */
export const stopWaiting = (cues: Cue[], ids: Set<number>) => (cues.some((c) => c.pend && ids.has(c.id)) ? cues.map((c) => (ids.has(c.id) ? { ...c, pend: undefined } : c)) : cues)

/** The words that went from translations made again from a masked text: known translations of the bleeped words. */
export function knownFromMasked(cues: Cue[], x: BleepCtx): string[] {
  return cues.flatMap((c) => {
    const src = source(c, x)
    if (!src.includes('****') || c.trs !== src || !c.tr) return []
    const pattern = new RegExp('^' + src.split('****').map(literal).join('[\\s\\S]*?') + '$')
    return (c.kept ?? []).filter((k) => k.src !== src && pattern.test(k.src)).flatMap((k) => lostWords(k.tr, c.tr!))
  })
}

/** The bleeped words of the video, one a neighbour's bleep covers too. */
export const bleepedTexts = (x: BleepCtx) => [...withCovered(x.words, x.bleeped)].filter((k) => x.words[k]).map((k) => x.words[k].text)
