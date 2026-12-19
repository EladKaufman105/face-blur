import { t } from '../i18n'
import { FacesLineIcon, ShieldAlertIcon, ShieldLineIcon, SpinnerLineIcon, WarnLineIcon } from './icons'

/** What the face blur is doing, as the status strip under the video says it. */
export type BlurStatus =
  /** Never turned on: neutral, no warning. */
  | { kind: 'off' }
  /** Faces are being looked for (0..1). */
  | { kind: 'detecting'; progress: number; /** The detector is still being made (its files and models load): nothing is found yet. */ preparing?: boolean }
  /** Blur is on and every face found is covered. */
  | { kind: 'ok'; blurred: number; total: number }
  /** Blur is on, and something is for the person to look at (persistent). */
  | { kind: 'check'; text: string; action: string }
  /** Blur is on, and faces would show in the export (persistent, with the one fix). */
  | { kind: 'blocked'; text: string; action: string }

/**
 * The status strip, directly under the video (never over the picture): one line, one state, at most one button. Blur off is grey and quiet; "protected"
 * (cyan) only when blur is on and everything found is covered; what needs a look or would show a face stays until it is dealt with.
 */
export function StatusStrip({ status, onOn, onCancel, onFix, low, busy }: { status: BlurStatus; onOn: () => void; onCancel: () => void; onFix: () => void; low?: boolean; /** A blur is being tracked: the buttons wait (as the Faces panel's Detect does). */ busy?: boolean }) {
  const k = status.kind
  return (
    <div class={'status-strip ' + k} role="status" data-state={k} data-low={low ? '1' : undefined}>
      {k === 'off' && <><FacesLineIcon size={20} /><span class="ss-text">{t('טשטוש כבוי')}</span><button class="ss-btn status-on" aria-label={t('הפעל טשטוש פנים')} disabled={busy} onClick={onOn}>{t('הפעל')}</button></>}
      {k === 'detecting' && <>
        <span class="ss-spin"><SpinnerLineIcon size={20} /></span>
        <bdi dir="ltr" class="ss-pct num">{Math.min(99, Math.floor(status.progress * 100))}%</bdi>
        <span class="ss-text ss-det"><span class="ss-label">{t('מזהה פנים…')}</span>{status.preparing && <span class="ss-hint">{t('טוען את מנוע הזיהוי…')}</span>}</span>
        <button class="ss-btn status-cancel" onClick={onCancel}>{t('ביטול')}</button></>}
      {k === 'ok' && <><ShieldLineIcon size={20} /><span class="ss-text">{t('מוגן: %d מתוך %d פנים מטושטשות', status.blurred, status.total)}</span></>}
      {k === 'check' && <><WarnLineIcon size={20} /><span class="ss-text">{status.text}</span><button class="ss-btn status-fix" disabled={busy} onClick={onFix}>{status.action}</button></>}
      {k === 'blocked' && <><ShieldAlertIcon size={20} /><span class="ss-text">{status.text}</span><button class="ss-btn status-fix" disabled={busy} onClick={onFix}>{status.action}</button></>}
    </div>
  )
}
