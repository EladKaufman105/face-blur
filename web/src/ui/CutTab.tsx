import { useState } from 'preact/hooks'
import { t, duration } from '../i18n'
import { addCut, cutAt, cutTotal, uncut, type Range } from '../lib/cutmap'
import { type Cue, type Word } from '../lib/subtitles'
import { cueWords } from './LineEdit'

import { wordSpan } from '../lib/subtitles'
import { CutIcon, SpeechIcon, SubtitlesIcon, UndoIcon } from './icons'
import { ActionItem, PanelActions, PanelPair, PanelPrimary } from './PanelButtons'
import { fitSeg } from './controls'
/** A spoken word's stretch (a word without a length gets the app's 80 ms): see [wordSpan] in the library. */
export { wordSpan, cueWords }

type Props = {
  cuts: Range[]
  onCuts: (r: Range[]) => void
  duration: number
  time: number
  /** The player's own time, now (the `time` lags a playing video by up to a tenth of a second). */
  now?: () => number
  cues: Cue[]
  words: Word[]
  /** Opens the Subtitles group's list: the one place to edit a line, cut a word and bleep it. */
  onOpenLines: () => void
  cutStart: number | null
  onCutStart: (at: number | null) => void
  busy: boolean
  onSilences: (minPause: number) => void
  onFillers: () => void
  onMakeSubtitles: () => void
  onPause: () => void
}

/**
 * Cutting stretches out of the video, as in the app: pauses and filler sounds automatically, a
 * stretch by hand, or words and sentences by tapping them in the text. Nothing is lost: every
 * cut can be put back, and the player jumps over them.
 */
export function CutTab(p: Props) {
  const [pause, setPause] = useState(0.8)
  const total = cutTotal(p.cuts)
  const here = cutAt(p.cuts, p.time)
  return (
    <section class="card cut" data-total={total.toFixed(3)}>
      <h3 class="section-title">{t('חיתוך')}</h3>
      <p class="small" style="margin:0">
        {p.cuts.length === 0
          ? t('עדיין לא נחתך כלום. חיתוך לא מוחק מהמקור, ואפשר להחזיר כל קטע.')
          : t('נחתכו %d קטעים · הסרטון %s במקום %s', p.cuts.length, duration(p.duration - total), duration(p.duration))}
      </p>

      <div class="mcard"><div class="mblock">
        <h4 class="caption">{t('שתיקה מעל')}</h4>
        <div ref={fitSeg} class="seg silence-len" role="radiogroup" aria-label={t('שתיקה מעל')}>
          {[0.5, 0.8, 1.2].map((s) => (
            <button class={pause === s ? 'on' : ''} role="radio" aria-checked={pause === s} onClick={() => setPause(s)}><bdi dir="ltr">{s.toFixed(1)}</bdi> {t('שנ׳')}</button>
          ))}
        </div>
      </div></div>
      <PanelPrimary cls="cut-silences" disabled={p.busy} onClick={() => p.onSilences(pause)}>
        {p.busy && <span class="spinner" aria-label={t('מחפש…')} />}
        {t('הסר שתיקות')}
      </PanelPrimary>
      {p.cutStart !== null && (
        <>
          <PanelPair cls="cut-pair">
            <button class="btn tonal on cut-end" onClick={() => {
              const at = p.now ? p.now() : p.time
              const a = Math.min(p.cutStart!, at), b = Math.max(p.cutStart!, at)
              p.onCutStart(null)
              if (b - a >= 0.04) p.onCuts(addCut(p.cuts, a, b))
            }}>{t('סיים כאן (%s שנ׳)', Math.abs(p.time - p.cutStart).toFixed(1))}</button>
            <button class="btn tonal cut-cancel" onClick={() => p.onCutStart(null)}>{t('ביטול')}</button>
          </PanelPair>
          <p class="small muted" style="margin:0">{t('הזז את ציר הזמן לסוף הקטע ולחץ "סיים כאן".')}</p>
        </>
      )}
      <PanelActions>
        <ActionItem cls="cut-fillers" icon={<SpeechIcon size={22} />} label={t('הסר "אממ" ו"אה"')} disabled={p.busy || p.words.length === 0} onClick={p.onFillers} />
        {p.cutStart === null && <ActionItem cls="cut-start" icon={<CutIcon size={22} />} label={t('התחל חיתוך כאן')} onClick={() => { p.onPause(); p.onCutStart(p.now ? p.now() : p.time) }} />}
        {here && <ActionItem cls="cut-restore-here" icon={<span class="flip"><UndoIcon size={22} /></span>} label={t('החזר את הקטע כאן')} onClick={() => p.onCuts(uncut(p.cuts, here[0], here[1]))} />}
        {p.cuts.length > 0 && <ActionItem cls="cut-clear" icon={<span class="flip"><UndoIcon size={22} /></span>} label={t('החזר הכל')} onClick={() => p.onCuts([])} />}
        {p.cues.length === 0
          ? <ActionItem cls="cut-subs" icon={<SubtitlesIcon size={22} />} label={t('צור כתוביות')} note={t('כדי לחתוך לפי הטקסט צריך קודם כתוביות: הן מסמנות מתי כל מילה נאמרת.')} opens onClick={p.onMakeSubtitles} />
          : <ActionItem cls="cut-lines" icon={<SubtitlesIcon size={22} />} label={t('חיתוך לפי הטקסט')} note={t('פותח את רשימת הכתוביות')} opens onClick={p.onOpenLines} />}
      </PanelActions>
    </section>
  )
}
