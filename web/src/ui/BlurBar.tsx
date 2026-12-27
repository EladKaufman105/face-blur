import { t } from '../i18n'
import { MAX_SCALE, MIN_SCALE } from '../lib/tracks'
import type { Track } from '../lib/types'
import { CtxActs } from './CtxActs'
import { CloseIcon, CutIcon, DeleteIcon, EndHereIcon, FaceIcon, ForwardIcon, RewindIcon, StartHereIcon, VisibleIcon } from './icons'

type Props = {
  track: Track
  label: string
  off: boolean
  /** How many stretches the selected blur's person has (more than one: it can be separated from the others). */
  segments?: number
  onSeparate?: () => void
  /** Following it, how far (0..1); null when not. */
  following: number | null
  onToggle: () => void
  onSplit: () => void
  onStart: () => void
  onEnd: () => void
  onFollow: (dir: number) => void
  onScale: (s: number) => void
  /** The strength of every blur (none with the solid cover, which has no strength). */
  strength?: number
  onStrength: (s: number) => void
  onDelete: () => void
  onCancelFollow: () => void
  onClose: () => void
}

/**
 * The selected blur's actions, as the app's bar for a selected clip: hide or show it, split it
 * at the playhead, start or end it here, follow it from here, its size, the strength of all of them, delete.
 */
export function BlurBar(p: Props) {
  if (p.following !== null) {
    return (
      <div class="ctx-bar" role="toolbar">
        <span class="ctx-color" />
        <strong class="small grow">{t('עוקב אחרי %s…', p.label)}</strong>
        <button class="btn ghost small-btn" onClick={p.onCancelFollow}>{t('ביטול')}</button>
      </div>
    )
  }
  const act = (label: string, Icon: (q: { size?: number }) => any, onClick: () => void, cls = '') => (
    <button class={'ctx-act ' + cls} onClick={onClick} title={label} aria-label={label}>
      <Icon size={20} />
      <span>{label}</span>
    </button>
  )
  return (
    <div class="ctx-bar" role="toolbar" aria-label={p.label}>
      <span class="ctx-color" />
      <strong class="small ctx-name">{p.label}</strong>
      <CtxActs>
        {act(p.off ? t('טשטש') : t('הצג'), p.off ? FaceIcon : VisibleIcon, p.onToggle, 'blur-toggle')}
        {act(t('פצל'), CutIcon, p.onSplit, 'blur-split')}
        {(p.segments ?? 1) > 1 && p.onSeparate && act(t('הפרד'), FaceIcon, p.onSeparate, 'blur-separate')}
        {act(t('התחלה כאן'), StartHereIcon, p.onStart, 'blur-start')}
        {act(t('סוף כאן'), EndHereIcon, p.onEnd, 'blur-end')}
        {act(t('עקוב אחורה'), RewindIcon, () => p.onFollow(-1), 'blur-back')}
        {act(t('עקוב קדימה'), ForwardIcon, () => p.onFollow(1), 'blur-fwd')}
        <label class="ctx-size">
          <span>{t('גודל')}</span>
          <input type="range" min={MIN_SCALE} max={MAX_SCALE} step={0.05} value={p.track.scale ?? 1} aria-label={t('גודל')} onInput={(e) => p.onScale(Number((e.currentTarget as HTMLInputElement).value))} />
        </label>
        {p.strength !== undefined && (
          <label class="ctx-size ctx-strength">
            <span>{t('עוצמת הטשטוש (כל הפנים)')}</span>
            <bdi dir="ltr" class="num">{Math.round(p.strength * 100)}%</bdi>
            <input type="range" min={0} max={1} step={0.01} value={p.strength} aria-label={t('עוצמת הטשטוש (כל הפנים)')} onInput={(e) => p.onStrength(Number((e.currentTarget as HTMLInputElement).value))} />
          </label>
        )}
        {act(t('מחק'), DeleteIcon, p.onDelete, 'danger blur-delete')}
      </CtxActs>
      <button class="icon-btn" aria-label={t('סגור')} title={t('סגור') + ' (Esc)'} onClick={p.onClose}><CloseIcon size={18} /></button>
    </div>
  )
}
