import { useEffect, useRef } from 'preact/hooks'
import { t } from '../i18n'
import { CloseIcon, FacesLineIcon } from './icons'

/** How far (px) a swipe goes before the notice is dismissed. */
const DISMISS = 56
const reduced = () => { try { return matchMedia('(prefers-reduced-motion: reduce)').matches } catch { return false } }

/**
 * A notice at the bottom edge with one action ("N faces found" with Undo; the subtitle timing's Reset): in its own color (not the timeline's), with an × and a swipe sideways (either way) to dismiss it. It does
 * not move anything (it is fixed to the screen, where the editor puts it so that it covers no alert, strip or picture, see Editor.tsx).
 */
export function NoticeToast({ cls, text, action, lift, onAction, onDismiss }: { cls: 'rerun-toast' | 'timing-toast'; text: string; action: string; lift: number | null; onAction: () => void; onDismiss: () => void }) {
  const ref = useRef<HTMLDivElement>(null)
  const gone = useRef(false)
  const timer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined)
  // (This notice only: when it is gone for another reason its own timer does not dismiss the next one.)
  useEffect(() => () => clearTimeout(timer.current), [])
  const dismiss = (dir: number) => {
    if (gone.current) return
    gone.current = true
    const el = ref.current
    if (!el || reduced()) { onDismiss(); return }
    el.style.transition = 'transform 160ms ease-in, opacity 160ms'
    el.style.transform = `translateX(${dir * 120}%)`
    el.style.opacity = '0'
    timer.current = setTimeout(onDismiss, 170)
  }
  const down = (e: PointerEvent) => {
    if ((e.target as Element).closest('button')) return
    const el = ref.current
    if (!el) return
    const x0 = e.clientX, y0 = e.clientY
    let dx = 0, drag = false
    const move = (m: PointerEvent) => {
      dx = m.clientX - x0
      const dy = m.clientY - y0
      if (!drag && Math.abs(dx) > 6 && Math.abs(dx) > Math.abs(dy)) drag = true
      if (drag) { el.style.transition = 'none'; el.style.transform = `translateX(${dx}px)`; el.style.opacity = String(Math.max(0.3, 1 - Math.abs(dx) / 240)) }
    }
    const end = () => {
      removeEventListener('pointermove', move); removeEventListener('pointerup', end); removeEventListener('pointercancel', end)
      if (!drag) return
      if (Math.abs(dx) >= DISMISS) dismiss(dx < 0 ? -1 : 1)
      else { el.style.transition = reduced() ? 'none' : 'transform 160ms, opacity 160ms'; el.style.transform = ''; el.style.opacity = '' }
    }
    addEventListener('pointermove', move); addEventListener('pointerup', end); addEventListener('pointercancel', end)
  }
  return (
    <div ref={ref} class={'snack notice-toast ' + cls} role="status" style={lift !== null ? { bottom: `${lift}px` } : undefined} onPointerDown={(e) => { e.stopPropagation(); down(e) }}>
      {cls === 'rerun-toast' && <span class="nt-ic" aria-hidden="true"><FacesLineIcon size={20} /></span>}
      <span class="snack-text">{text}</span>
      <button class={cls === 'rerun-toast' ? 'rerun-undo' : 'timing-reset'} onClick={onAction}>{action}</button>
      <button class="snack-x" aria-label={t('סגור')} title={t('סגור')} onClick={() => dismiss(1)}><CloseIcon size={18} /></button>
    </div>
  )
}
