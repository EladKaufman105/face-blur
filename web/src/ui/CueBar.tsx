import { useEffect, useRef } from 'preact/hooks'
import { t } from '../i18n'
import { MAX_SPEAKERS } from '../lib/speakers'
import { tokensOf, type Cue } from '../lib/subtitles'
import type { HiddenKind } from '../lib/linetranslate'
import { TrHidden, TrLabel, type LineState } from './LineTranslate'
import { CloseIcon, CutIcon, DeleteIcon, EditIcon, EndHereIcon, MergeIcon, StartHereIcon } from './icons'
import { SpeakerDot } from './Speakers'
import { CtxActs } from './CtxActs'
import { PanelPrimary } from './PanelButtons'

type Props = {
  cue: Cue
  /** Whether there is one after it (to merge with) or before it (the last one merges with the one before). */
  hasNext: boolean
  hasPrev: boolean
  /** Some subtitle has a translation: the translation field shows for each (as the app's), empty where there is none. */
  hasTranslation?: boolean
  /** The properties (text, translation, speaker, times) are shown under the bar; on a phone they open from "Edit text". */
  open: boolean
  onOpen: (open: boolean) => void
  /** A phone shows the properties as a sheet over the editor; a wider screen under the bar. */
  sheet: boolean
  /** The subtitles have speakers found (more than one): the speaker's dot shows. */
  speakers: number
  /** A bleeped word of it is in none of its words' places in the text: it may show. */
  warn?: boolean
  /** Why its translation is hidden in the video (it could give a bleeped word away); null: it isn't. */
  trHidden?: HiddenKind | null
  /** Its "Translate" button. */
  trState: LineState
  onTranslate: () => void
  onApprove: () => void
  /** Split before the word at this character of the text. */
  onSplitAt: (at: number) => void
  color: string
  chosen?: string[]
  onStart: () => void
  onEnd: () => void
  onSplit: () => void
  onMerge: () => void
  /** Merge with the one before it, or with the one after it (the properties offer both, as the app's subtitle editor). */
  onMergePrev: () => void
  onMergeNext: () => void
  onDelete: () => void
  onText: (text: string) => void
  onTranslation: (tr: string) => void
  onSpeaker: (s: number) => void
  onClose: () => void
  /** The properties are in a tablet's side panel: the bar has no "Edit text" (it would open nothing). */
  noEdit?: boolean
}

/** A time as m:ss.s (the decimals tell a retimed edge from the one next to it). */
export function stamp(sec: number): string {
  const s = Math.max(0, sec)
  const m = Math.floor(s / 60)
  return `${m}:${(s - m * 60).toFixed(1).padStart(4, '0')}`
}

type FieldsProps = Pick<Props, 'cue' | 'hasTranslation' | 'speakers' | 'warn' | 'trHidden' | 'trState' | 'onTranslate' | 'onApprove' | 'onSplitAt' | 'color' | 'chosen' | 'onText' | 'onTranslation' | 'onSpeaker' | 'hasPrev' | 'hasNext' | 'onMergePrev' | 'onMergeNext'>

/** [brief]: the times alone (the phone sheet's title row has no room for the length). */
function CueTimes({ cue: c, brief }: { cue: Cue; brief?: boolean }) {
  return (
    <>
      <strong class="cue-times num" dir="ltr">{stamp(c.start)} – {stamp(c.end)}</strong>
      {!brief && <span class="small muted num" dir="ltr">{t('%s שנ׳', (c.end - c.start).toFixed(1))}</span>}
    </>
  )
}

/** The subtitle's properties, as the app's: its text, translation, speaker and times, and merging with the one before or after it. */
function CueFields(p: FieldsProps & { cls: string; noTimes?: boolean; children?: any }) {
  const c = p.cue
  const tokens = tokensOf(c.text)
  return (
    <div class={'cue-props ' + p.cls}>
      <div class="mcard"><div class="mblock">
      <label class="cue-field">
        <span class="small muted">{t('טקסט')}</span>
        <textarea class="cue-text cue-prop-text" dir="auto" rows={2} value={c.text} onInput={(e) => p.onText((e.currentTarget as HTMLTextAreaElement).value)} />
      </label>
      {(c.tr !== undefined || p.hasTranslation) && (
        <div class="cue-field">
          <TrLabel state={p.trState} onTranslate={p.onTranslate} />
          <textarea class="cue-text cue-prop-tr" dir="auto" rows={2} aria-label={t('תרגום')} value={c.tr ?? ''} onInput={(e) => p.onTranslation((e.currentTarget as HTMLTextAreaElement).value)} />
        </div>
      )}
      {p.warn && <p class="small cue-mask-warn" role="alert" style="margin:0;color:var(--primary)">{t('מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות. בדוק אותה: תקן את הטקסט, או צפצף את המילה שוב.')}</p>}
      {p.trHidden && <TrHidden boxed kind={p.trHidden} onApprove={p.onApprove} />}
      </div></div>
      {(p.speakers > 0 || !p.noTimes) && (
        <div class="row cue-prop-row">
          {p.speakers > 0 && (
            <>
              <span class="small">{t('דובר')}</span>
              <SpeakerDot speaker={c.speaker} color={p.color} chosen={p.chosen} max={Math.min(MAX_SPEAKERS, p.speakers + 1)} onChange={p.onSpeaker} />
            </>
          )}
          {!p.noTimes && (
            <>
              <div class="grow" />
              <CueTimes cue={c} />
            </>
          )}
        </div>
      )}
      {tokens.length > 1 && (
        <div class="cue-split-card">
          <span class="small muted">{t('פיצול: הקש על המילה שתתחיל כתובית חדשה')}</span>
          <div class="cue-split-words" dir="auto">
            {tokens.map((w, k) => <button type="button" class="cue-split-word" disabled={k === 0} onClick={() => p.onSplitAt(w.i)}>{w.t}</button>)}
          </div>
        </div>
      )}
      {p.children}
      <div class="p-pair cue-merge-row">
        <button class="btn tonal cue-merge-prev" disabled={!p.hasPrev} onClick={p.onMergePrev}>{t('מזג עם הקודמת')}</button>
        <button class="btn tonal cue-merge-next" disabled={!p.hasNext} onClick={p.onMergeNext}>{t('מזג עם הבאה')}</button>
      </div>
    </div>
  )
}

/**
 * A tablet's side panel with a subtitle selected (as the app's properties panel there): its text, translation, speaker
 * and times, start or end it at the playhead, split it there, merge it with the one before or after, delete it.
 */
export function CueSidePanel(p: Props) {
  return (
    // Esc closes it from its fields too (the editor's own keys skip text fields).
    <section class="card cue-side" aria-label={t('כתובית')} onKeyDown={(e) => { if (e.key === 'Escape') { e.stopPropagation(); p.onClose() } }}>
      <div class="row">
        <h3 class="section-title grow" style="margin:0">{t('כתובית')}</h3>
        <button class="icon-btn" aria-label={t('סגור')} title={t('סגור') + ' (Esc)'} onClick={p.onClose}><CloseIcon size={18} /></button>
      </div>
      <CueFields {...p} cls="in-side">
        <div class="p-pair cue-side-acts">
          <button class="btn tonal cue-side-start" onClick={p.onStart}>{t('התחלה כאן')}</button>
          <button class="btn tonal cue-side-end" onClick={p.onEnd}>{t('סוף כאן')}</button>
          <button class="btn tonal cue-side-split" onClick={p.onSplit}>{t('פצל כאן')}</button>
          <button class="btn tonal danger cue-side-delete" onClick={p.onDelete}>{t('מחק')}</button>
        </div>
      </CueFields>
    </section>
  )
}

/**
 * The selected subtitle's actions, as the app's bar for a selected subtitle (and its properties): start or end it at the
 * playhead, split it there, merge it with the next one (the last one with the one before), delete it, edit its text;
 * its properties are the text, the translation, the speaker and its times.
 */
export function CueBar(p: Props) {
  const c = p.cue
  const act = (label: string, Icon: (q: { size?: number }) => any, onClick: () => void, cls = '', name = label) => (
    <button class={'ctx-act ' + cls} onClick={onClick} title={name} aria-label={name}>
      <Icon size={20} />
      <span>{label}</span>
    </button>
  )
  // (The label on the button is the short one, the whole is its name for a screen reader and its tooltip.)
  const merge = p.hasNext ? t('מזג עם הבאה') : t('מזג עם הקודמת')
  const props = <CueFields {...p} cls={p.sheet ? 'in-sheet' : ''} noTimes={p.sheet} />
  // A phone's sheet: closed with Esc as well, and the text field is where the focus goes.
  const field = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (!(p.sheet && p.open)) return
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); p.onOpen(false) } }
    addEventListener('keydown', key, true)
    field.current?.querySelector('textarea')?.focus()
    return () => removeEventListener('keydown', key, true)
  }, [p.sheet, p.open])
  return (
    <>
      <div class="ctx-bar cue-bar" role="toolbar" aria-label={t('כתובית')}>
        <span class="ctx-color" style="background:var(--amber)" />
        <div class="ctx-name cue-name">
          <strong class="small">{t('כתובית')}</strong>
          <span class="small muted num cue-bar-times" dir="ltr">{stamp(c.start)} – {stamp(c.end)}</span>
        </div>
        <CtxActs>
          {act(t('התחלה כאן'), StartHereIcon, p.onStart, 'cue-start')}
          {act(t('סוף כאן'), EndHereIcon, p.onEnd, 'cue-end')}
          {act(t('פצל'), CutIcon, p.onSplit, 'cue-split')}
          {(p.hasNext || p.hasPrev) && act(t('מזג'), MergeIcon, p.onMerge, 'cue-merge', merge)}
          {!p.noEdit && act(t('ערוך טקסט'), EditIcon, () => p.onOpen(!p.open), 'cue-edit')}
          {act(t('מחק'), DeleteIcon, p.onDelete, 'danger cue-delete')}
        </CtxActs>
        <button class="icon-btn" aria-label={t('סגור')} title={t('סגור') + ' (Esc)'} onClick={p.onClose}><CloseIcon size={18} /></button>
      </div>
      {p.open && !p.sheet && props}
      {p.open && p.sheet && (
        <div class="sheet-back cue-sheet-back" onClick={(e) => { if (e.target === e.currentTarget) p.onOpen(false) }}>
          <div class="sheet cue-sheet" role="dialog" aria-modal="true" aria-label={t('עריכת כתובית')} ref={field}>
            <div class="row cue-sheet-head">
              <h3 class="section-title grow" style="margin:0">{t('עריכת כתובית')}</h3>
              <CueTimes cue={c} brief />
              <button class="icon-btn" aria-label={t('סגור')} onClick={() => p.onOpen(false)}><CloseIcon size={20} /></button>
            </div>
            <div class="sheet-body">
              {props}
              <div class="p-pair cue-sheet-acts">
                <button class="btn tonal" onClick={p.onStart}>{t('התחלה כאן')}</button>
                <button class="btn tonal" onClick={p.onEnd}>{t('סוף כאן')}</button>
              </div>
            </div>
            <PanelPrimary onClick={() => p.onOpen(false)}>{t('סיום')}</PanelPrimary>
          </div>
        </div>
      )}
    </>
  )
}
