// The translation field's "Translate" button and the hidden translation's note, the same wherever one subtitle is edited.
import { useEffect, useRef, useState } from 'preact/hooks'
import { t } from '../i18n'
import { translateAll, guessLang, LANG_NAMES } from '../lib/translate'
import { saveTarget } from '../lib/translatepref'
import { useTask } from '../lib/tasks'
import { canApprove, onItsWay, lineOffered, lineResult, lineSource, lineTarget, type HiddenKind, type LineCtx } from '../lib/linetranslate'
import type { Cue } from '../lib/subtitles'
import { TranslateIcon } from './icons'
import { WarnBox } from './controls'
import { useEscape } from './RerunSheet'

export type LineState = 'hidden' | 'ready' | 'running' | 'blocked'
/** [ask]: the speech language of a line whose "Translate" found no language chosen; the question is open. */
export type LineTranslate = { state: (c: Cue) => LineState; run: (id: number) => void; ask?: string | null; closeAsk?: () => void }

/**
 * Translating one subtitle: one at a time, and not while something else makes or translates subtitles. [ctx] is read
 * again when the answer comes, so a subtitle edited meanwhile keeps what was typed. [apply] is one undo step.
 */
export function useLineTranslate(ctx: LineCtx, busy: boolean, apply: (cues: Cue[]) => void, notify: (text: string) => void): LineTranslate {
  const [run, setRun] = useState<{ id: number; stage: 'download' | 'translate'; p: number } | null>(null)
  useTask('translate-line', run?.stage === 'download' ? { kind: 'translate', label: t('מוריד את חבילת השפה…'), progress: run.p } : null)
  const latest = useRef({ ctx, apply, notify })
  latest.current = { ctx, apply, notify }
  const running = useRef(false)
  const ctl = useRef<AbortController | null>(null)
  const [ask, setAsk] = useState<string | null>(null)
  useEffect(() => () => ctl.current?.abort(), [])
  const go = async (id: number) => {
    const x = latest.current.ctx
    const c = x.cues.find((q) => q.id === id)
    if (!c || running.current || busy || !lineOffered(c, x)) return
    const to = lineTarget(c, x.cues)
    if (!to) { setAsk(guessLang(c.text)); return }
    running.current = true
    const abort = (ctl.current = new AbortController())
    const source = lineSource(c, x), was = c.tr ?? ''
    setRun({ id, stage: 'translate', p: 0 })
    try {
      // Straight from the tap: the browser downloads a language pack only then.
      const [out] = await translateAll([source], guessLang(c.text), to, (stage, p) => setRun({ id, stage, p }), abort.signal)
      const next = lineResult(id, source, was, out, latest.current.ctx)
      if (next) latest.current.apply(next)
    } catch (e) {
      if (!abort.signal.aborted) latest.current.notify(String((e as Error)?.message) === 'unavailable' ? t('הדפדפן לא מתרגם בין השפות האלה.') : t('התרגום נכשל: %s', String((e as Error)?.message ?? e)))
    } finally {
      running.current = false
      setRun(null)
    }
  }
  return {
    state: (c) => (run?.id === c.id || onItsWay(c, ctx) ? 'running' : !lineOffered(c, ctx) ? 'hidden' : run || busy ? 'blocked' : 'ready'),
    run: go,
    ask,
    closeAsk: () => setAsk(null),
  }
}

/** "Translate" on one line with no language chosen: it asks which, and translates nothing by itself. */
export function TargetAsk({ from, onClose }: { from: string; onClose: () => void }) {
  useEscape(onClose)
  return (
    <div class="sheet-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="sheet target-ask" role="dialog" aria-modal="true" aria-label={t('בחר לאיזו שפה לתרגם.')}>
        <h2 class="sheet-title">{t('בחר לאיזו שפה לתרגם.')}</h2>
        <div class="sheet-body">
          <div class="seg translate-to" role="radiogroup" aria-label={t('תרגום ל…')} style={{ gridTemplateColumns: `repeat(${LANG_NAMES.filter(([code]) => code !== from).length}, 1fr)` }}>
            {LANG_NAMES.filter(([code]) => code !== from).map(([code, label]) => (
              <button type="button" role="radio" aria-checked={false} onClick={() => { saveTarget(code); onClose() }}>{t(label)}</button>
            ))}
          </div>
        </div>
        <div class="actions">
          <button type="button" class="btn ghost target-ask-cancel" onClick={onClose}>{t('ביטול')}</button>
        </div>
      </div>
    </div>
  )
}

/** The translation field's label with the button at its end. The button's room is always kept, so nothing moves while typing. */
export function TrLabel({ state, onTranslate }: { state: LineState; onTranslate: () => void }) {
  return (
    <div class="tr-label">
      <span class="small muted">{t('תרגום')}</span>
      <button type="button" class="btn tonal small-btn tr-line" style={state === 'hidden' ? { visibility: 'hidden' } : undefined} disabled={state !== 'ready'} onClick={onTranslate}>
        <TranslateIcon size={16} /> {state === 'running' ? t('מתרגם…') : t('תרגם')}
      </button>
    </div>
  )
}

const HIDDEN_TEXT: Record<HiddenKind, string> = {
  'ask': 'התרגום לא מוצג בסרטון: אולי יש בו מילה מצופצפת, או התרגום שלה.',
  'says': 'התרגום לא מוצג בסרטון: מופיעה בו המילה המצופצפת. תקן אותו, או תרגם שוב.',
  'ask-persian': 'התרגום לא מוצג בסרטון: אולי יש בו מילה מצופצפת, או התרגום שלה. אין תרגום מפרסית.',
  'says-persian': 'התרגום לא מוצג בסרטון: מופיעה בו המילה המצופצפת. תקן אותו.',
  'ask-none': 'התרגום לא מוצג בסרטון: אולי יש בו מילה מצופצפת, או התרגום שלה.',
  'says-none': 'התרגום לא מוצג בסרטון: מופיעה בו המילה המצופצפת. תקן אותו.',
  'unknown': 'התרגום לא מוצג בסרטון, ואי אפשר לאשר אותו: יש צפצוף שלא ידוע איזו מילה הוא מכסה. תרגם שוב, או בטל את הצפצוף הזה.',
  'unknown-persian': 'התרגום לא מוצג בסרטון, ואי אפשר לאשר אותו: יש צפצוף שלא ידוע איזו מילה הוא מכסה. אין תרגום מפרסית, אז בטל את הצפצוף הזה.',
  'unknown-none': 'התרגום לא מוצג בסרטון, ואי אפשר לאשר אותו: יש צפצוף שלא ידוע איזו מילה הוא מכסה. בטל את הצפצוף הזה.',
  'translating': 'מתרגם…',
}

/** "Translate" beside an open line's translation, as an icon. Its room is kept when there is nothing to do, so the text doesn't move. */
export function TranslateIconButton({ state, onTranslate }: { state: LineState; onTranslate: () => void }) {
  const label = state === 'running' ? t('מתרגם…') : t('תרגם')
  return (
    <button type="button" class="tr-line tr-icon" style={state === 'hidden' ? { visibility: 'hidden' } : undefined} disabled={state !== 'ready'} aria-label={label} title={label} onClick={onTranslate}>
      {state === 'running' ? <span class="spinner" /> : <TranslateIcon size={22} />}
    </button>
  )
}

/** Why the translation is not shown, and, on an open line ([onApprove]), "I checked, show it" where it doesn't say a bleeped word. */
export function TrHidden({ kind, onApprove, boxed }: { kind: HiddenKind; onApprove?: () => void; boxed?: boolean }) {
  const approve = onApprove && canApprove(kind) && <button type="button" class="btn tonal small-btn tr-approve" onClick={onApprove}>{t('בדקתי, להציג')}</button>
  return (
    <div class="cue-tr-hidden">
      {boxed
        ? <WarnBox cls="small tr-box"><span>{t(HIDDEN_TEXT[kind])}</span>{approve}</WarnBox>
        : <><p class="small muted" style="margin:0">{t(HIDDEN_TEXT[kind])}</p>{approve}</>}
    </div>
  )
}
