import { useEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import { allTemplates, templatesLoaded } from '../lib/templatestore'
import { categoriesOf, type Template, type TemplateCategory } from '../lib/template'
import { templateLabel } from './TemplatePicker'
import { CloseIcon, AddIcon } from './icons'
import './templates-en'
import { ActionItem, PanelActions } from './PanelButtons'

/** What each category of a template turns on, in a word. */
const WHAT: Record<TemplateCategory, string> = { blur: 'טשטוש פנים', subs: 'כתוביות', voice: 'קול', cuts: 'חיתוך', background: 'רקע\u200E', stabilize: 'ייצוב', export: 'ייצוא' }

/** One line: what the template turns on ("Face blur · Subtitles"). */
export const summaryOf = (tp: Template): string => {
  const cats = categoriesOf(tp).filter((c) => !(c === 'blur' && tp.blur?.none))
  const names = cats.map((c) => t(WHAT[c]))
  if (tp.blur?.none) names.unshift(t('בלי טשטוש פנים'))
  return names.join(' · ') || t('בלי שינוי')
}
/** Whether applying it turns face blur on (and so starts the detection). */
export const blursFaces = (tp: Template | null) => !!tp?.blur && !tp.blur.none

/**
 * The editor's "Template" sheet: the templates, each with a line on what it turns on, "Apply", and saving the editor's settings as a new template.
 * A template with face blur starts the face detection in the background when it is applied.
 */
export function TemplateSheet({ onApply, onSave, onClose }: { onApply: (tp: Template) => void; onSave: () => void; onClose: () => void }) {
  void templatesLoaded.value
  const list = allTemplates.value
  const [pick, setPick] = useState<string | null>(null)
  useEffect(() => {
    const key = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    addEventListener('keydown', key)
    return () => removeEventListener('keydown', key)
  }, [])
  const chosen = list.find((x) => x.id === pick) ?? null
  return (
    <div class="sheet-back" onClick={(e) => { if (e.target === e.currentTarget) onClose() }}>
      <div class="sheet template-sheet" role="dialog" aria-modal="true" aria-label={t('תבנית')}>
        <div class="row">
          <h2 class="grow sheet-title">{t('תבנית')}</h2>
          <button class="icon-btn" aria-label={t('סגור')} onClick={onClose}><CloseIcon /></button>
        </div>
        <div class="sheet-body">
          <p class="small muted" style="margin:0">{t('תבנית מפעילה כמה הגדרות בבת אחת. אפשר לשנות כל דבר אחר כך.')}</p>
          <div class="tpl-list" role="radiogroup" aria-label={t('תבניות')}>
            <button class={'tpl-opt' + (pick === null ? ' on' : '')} role="radio" aria-checked={pick === null} data-tpl="none" onClick={() => setPick(null)}>
              <span class="radio" aria-hidden="true" />
              <span class="grow"><b>{t('בלי תבנית')}</b><span class="small muted">{t('בלי שינוי: ההגדרות נשארות כמו שהן')}</span></span>
            </button>
            {list.map((tp) => (
              <button class={'tpl-opt' + (pick === tp.id ? ' on' : '')} role="radio" aria-checked={pick === tp.id} data-tpl={tp.id} onClick={() => setPick(tp.id)}>
                <span class="radio" aria-hidden="true" />
                <span class="grow"><b><bdi>{templateLabel(tp)}</bdi></b><span class="small muted tpl-sum">{summaryOf(tp)}</span></span>
              </button>
            ))}
          </div>
          <PanelActions><ActionItem cls="save-template-btn" icon={<AddIcon size={22} />} label={t('שמור את ההגדרות כתבנית')} opens onClick={onSave} /></PanelActions>
        </div>
        {/* Last and pinned: what the chosen one does, and the button. */}
        <div class="actions tpl-actions">
          {blursFaces(chosen) && <p class="small muted tpl-blur-note" role="note">{t('התבנית כוללת טשטוש. כשמחילים אותה, מתחיל זיהוי פנים ברקע ואפשר להמשיך לערוך.')}</p>}
          <button class="btn primary tpl-apply" onClick={() => (chosen ? onApply(chosen) : onClose())}>{t('החל תבנית')}</button>
        </div>
      </div>
    </div>
  )
}
