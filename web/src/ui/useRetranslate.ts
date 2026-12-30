// Runs what waits after a change of the bleeps (lib/retranslate.ts): a short moment after the last tap, in the background, in one
// go per pair of languages. It never downloads: where the browser can't translate a pair right now, the translation stays hidden.
// An answer is no undo step. The app's edit/AutoTranslate.kt.
import { useEffect, useRef, useState } from 'preact/hooks'
import { t } from '../i18n'
import { canTranslate, guessLang, translatableFrom, translateAll } from '../lib/translate'
import { lineTarget } from '../lib/linetranslate'
import { mentions, knownOf, usableAnswer } from '../lib/knownwords'
import { arrived, autoWork, bleepedTexts, checked, knownFromMasked, stopWaiting, type BleepCtx } from '../lib/retranslate'
import type { Cue } from '../lib/subtitles'

/** How long after the last tap the translator starts, and how long an export waits for it. */
export const RETRANSLATE_DELAY_MS = 700
export const EXPORT_WAIT_MS = 15000

const written = (text: string) => { const l = guessLang(text); return l === 'fa' ? 'ar' : l }

/** Whether the pair translates now, with nothing to download. */
async function ready(from: string, to: string): Promise<boolean> {
  try { return (await (globalThis as any).Translator.availability({ sourceLanguage: from, targetLanguage: to })) === 'available' } catch { return false }
}

export type Retranslate = {
  /** The subtitles whose translation is on its way. */
  coming: Set<number>
  /** For an export: runs what waits at once, and resolves when it is done or after a while. The ids left waiting or failed are the caller's to see. */
  settle: () => Promise<number>
}

export function useRetranslate(cues: Cue[], x: BleepCtx, maskOn: boolean, hidden: (c: Cue, cues: Cue[]) => boolean, apply: (next: Cue[]) => void, notify: (text: string) => void): Retranslate {
  const latest = useRef({ cues, x, maskOn, apply, notify, hidden })
  latest.current = { cues, x, maskOn, apply, notify, hidden }
  const coming = new Set(maskOn && canTranslate() ? cues.filter((c) => c.pend).map((c) => c.id) : [])
  const running = useRef(false)
  const [round, setRound] = useState(0)
  const waiters = useRef<(() => void)[]>([])
  const ctl = useRef<AbortController | null>(null)
  // The editor was closed: nothing that waited goes on.
  const gone = useRef(false)
  useEffect(() => () => { gone.current = true; ctl.current?.abort() }, [])

  /** [cues] as they are after a change made here (the screen renders them a moment later). */
  const put = (next: Cue[] | null) => {
    if (!next || next === latest.current.cues) return false
    latest.current = { ...latest.current, cues: next }
    latest.current.apply(next)
    return true
  }

  const run = async () => {
    if (running.current || !latest.current.maskOn || !canTranslate()) return
    running.current = true
    const signal = (ctl.current = new AbortController()).signal
    try {
      const { cues: at, x: ctx } = latest.current
      const work = autoWork(at, ctx)
      type Line = { text: string; from: string; to: string }
      const known = new Map<string, boolean>()
      const can = async (from: string, to: string) => {
        const key = from + '>' + to
        if (!known.has(key)) known.set(key, await ready(from, to))
        return known.get(key)!
      }
      const dead = new Set<number>()
      const translate: (Line & { item: (typeof work.translate)[number] })[] = []
      for (const item of work.translate) {
        const c = at.find((q) => q.id === item.id)!
        const from = guessLang(c.text), to = lineTarget(c, at)
        if (translatableFrom(from) && (await can(from, to))) translate.push({ text: item.source, from, to, item })
        else dead.add(item.id)
      }
      const check: { item: (typeof work.check)[number]; same: string[]; ask: Line[] }[] = []
      for (const item of work.check) {
        const to = written(item.translation)
        const same: string[] = [], ask: Line[] = []
        let ok = true
        for (const word of bleepedTexts(ctx)) {
          const from = guessLang(word)
          if (!/\p{L}/u.test(word) || from === to) same.push(word)
          else if (translatableFrom(from) && (await can(from, to))) ask.push({ text: word, from, to })
          else ok = false
        }
        if (ok) check.push({ item, same, ask })
        else dead.add(item.id)
      }
      // Anything that waits and has nothing to be done with (no text to check) stops too.
      for (const c of at) if (c.pend && !work.translate.some((w) => w.id === c.id) && !work.check.some((w) => w.id === c.id)) dead.add(c.id)
      if (signal.aborted) return
      put(stopWaiting(latest.current.cues, dead))
      // One call to the translator per pair of languages; a failed one leaves its subtitles hidden.
      const answers = new Map<string, string>()
      const key = (l: Line) => l.from + '>' + l.to + '>' + l.text
      const pairs = new Map<string, Map<string, Line>>()
      for (const l of [...translate, ...check.flatMap((c) => c.ask)]) {
        const pair = l.from + '>' + l.to
        if (!pairs.has(pair)) pairs.set(pair, new Map())
        pairs.get(pair)!.set(l.text, l)
      }
      for (const set of pairs.values()) {
        const lines = [...set.values()]
        try {
          const out = await translateAll(lines.map((l) => l.text), lines[0].from, lines[0].to, () => {}, signal)
          lines.forEach((l, i) => answers.set(key(l), out[i]))
        } catch (e) {
          if (signal.aborted) return
          console.warn('translation after a bleep failed', e)
        }
      }
      let replaced = false
      for (const l of translate) {
        const out = answers.get(key(l)) ?? ''
        if (put(arrived(latest.current.cues, l.item, out, latest.current.x)) && out.trim() && l.item.byHand) replaced = true
      }
      // After the new translations: what went from them is known of the words too.
      const lost = knownFromMasked(latest.current.cues, latest.current.x)
      for (const c of check) {
        const got = c.ask.map((l) => answers.get(key(l)))
        const passed = got.every((g, i) => usableAnswer(g ?? '', c.ask[i].text, c.ask[i].to)) && !mentions(c.item.translation, [...knownOf([...c.same, ...(got as string[])]), ...lost])
        put(checked(latest.current.cues, c.item, passed, latest.current.x))
      }
      if (replaced) latest.current.notify(t('תרגום שתוקן ביד הוחלף בתרגום חדש, כי אי אפשר לדעת שהוא לא מציג את המילה המצופצפת.'))
    } finally {
      running.current = false
      setRound((n) => n + 1)
    }
  }

  // Each further tap starts the short wait again.
  const signature = [...coming].map((id) => { const c = cues.find((q) => q.id === id)!; return id + c.pend! + c.text + (c.tr ?? '') }).join('|')
  useEffect(() => {
    if (!signature) return
    const timer = setTimeout(run, RETRANSLATE_DELAY_MS)
    return () => clearTimeout(timer)
  }, [signature, x.bleeped, round])
  useEffect(() => {
    if (coming.size === 0) waiters.current.splice(0).forEach((done) => done())
  })

  const settle = () => new Promise<number>((resolve) => {
    const waited = new Set(latest.current.cues.filter((c) => c.pend).map((c) => c.id))
    if (!latest.current.maskOn || !canTranslate() || waited.size === 0) return resolve(0)
    let timer = 0
    const done = () => {
      clearTimeout(timer)
      if (gone.current) return
      const now = latest.current.cues
      resolve(now.filter((c) => waited.has(c.id) && !!c.tr?.trim() && latest.current.hidden(c, now)).length)
    }
    waiters.current.push(done)
    timer = setTimeout(() => { waiters.current = waiters.current.filter((w) => w !== done); done() }, EXPORT_WAIT_MS) as unknown as number
    void run()
  })

  return { coming, settle }
}
