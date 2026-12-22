import { t } from '../i18n'
import { CheckIcon, UndoIcon } from './icons'
import { CtxActs } from './CtxActs'

/**
 * The bar of a cut stretch the user tapped on the timeline (the same pattern as the selected clip's bar, `ctx-bar`): bring the stretch
 * back, or close the bar. Nothing offers this while the playhead merely passes over a cut, so the video never changes size then.
 */
export function CutBar({ onRestore, onClose }: { onRestore: () => void; onClose: () => void }) {
  return (
    <div class="ctx-bar cut-bar" role="toolbar" aria-label={t('קטע חתוך')}>
      <span class="ctx-color" />
      <strong class="small ctx-name">{t('קטע חתוך')}</strong>
      <CtxActs>
        <button class="ctx-act cut-restore" onClick={onRestore} title={t('החזר')} aria-label={t('החזר')}>
          <UndoIcon size={20} />
          <span>{t('החזר')}</span>
        </button>
      </CtxActs>
      <button class="icon-btn cut-bar-close" aria-label={t('סיום')} title={t('סיום') + ' (Esc)'} onClick={onClose}><CheckIcon size={20} /></button>
    </div>
  )
}
