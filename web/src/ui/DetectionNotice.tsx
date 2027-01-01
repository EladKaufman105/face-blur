import { useEffect, useState } from 'preact/hooks'
import { t } from '../i18n'
import type { ReducedBy } from '../lib/reducedby'
import { CloseIcon, WarnLineIcon } from './icons'

/** The three caveats a detection can carry. */
export type NoticeKind = 'reduced' | 'fast' | 'selfie'

/** What each says once: a short title, and one plain sentence of what happened and what to do. */
/** What happened to a reduced detection, by its reason (the card, the alert's body and the export footer all say the same): the whole sentence, and the short one. */
export function reducedWhy(by?: ReducedBy): { text: string; short: string } {
  const check = t('עבור על הסרטון ובדוק שכל הפנים מטושטשות.')
  if (by === 'memory') { const s = t('הדפדפן סגר את הדף בגלל זיכרון, אז הזיהוי רץ בגודל קטן יותר ובלי אריחים.'); return { short: s, text: `${s} ${check}` } }
  if (by === 'both') { const s = t('הדפדפן סגר את הדף בגלל זיכרון, והמכשיר גם איטי, אז נבדקו פחות פריימים, בגודל קטן יותר ובלי אריחים.'); return { short: s, text: `${s} ${check}` } }
  return { short: t('המכשיר איטי, אז נבדקו פחות פריימים ובגודל קטן יותר.'), text: t('המכשיר איטי, אז נבדקו פחות פריימים ובגודל קטן יותר. עבור על הסרטון ובדוק שכל הפנים מטושטשות.') }
}

function words(k: NoticeKind, by?: ReducedBy): { title: string; text: string } {
  // After the browser closed the page for memory the lighter pass says that (lib/lowmem.ts), not that the device is slow.
  if (k === 'reduced') return { title: t('זיהוי חלקי'), text: reducedWhy(by).text }
  if (k === 'fast') return { title: t('זיהוי מהיר'), text: t('זיהוי מהיר מפספס פחות פנים מבעבר, אבל עלול לטשטש גם כמה דברים שאינם פנים. בקהל כדאי לבדוק את התוצאה בעורך לפני ששומרים או משתפים.') }
  return { title: t('מצב סלפי'), text: t('מצב סלפי מהיר מאוד, אבל מיועד לאדם אחד קרוב למצלמה. פנים קטנות או רחוקות ברקע עלולות לא להיטשטש. צפה בתוצאה לפני שמשתפים.') }
}

/**
 * What a lighter detection (reduced: a slow device checked fewer frames at a smaller size; fast; selfie) may have missed: a card with a short title, the one
 * sentence and a close button. Closed with its button, it is gone from the editor (no chip). The export sheet's footer repeats it (ExportSheet `lighter`), whether the card was closed or not.
 * [reduced] (by default, unless [fast] or [selfie]): detection ran lighter.
 */
export function DetectionNotice({ fast, selfie, reduced = !fast && !selfie, by, closed = [], onToggle, line }: { fast?: boolean; selfie?: boolean; reduced?: boolean; by?: ReducedBy; closed?: NoticeKind[]; onToggle?: (k: NoticeKind, close: boolean) => void; /** One line each whatever the screen's height (a computer that is short of room). */ line?: boolean }) {
  const kinds: NoticeKind[] = [...(reduced ? ['reduced' as const] : []), ...(fast ? ['fast' as const] : []), ...(selfie ? ['selfie' as const] : [])]
  return (
    <>
      {kinds.map((k) => <Notice kind={k} by={by} closed={closed.includes(k)} onToggle={onToggle} line={line} />)}
    </>
  )
}

/** A short screen (the same query as styles.css's): the card is one line then, and a tap opens it. */
export function useShortScreen(height = 600): boolean {
  const q = typeof matchMedia === 'function' ? matchMedia(`(max-height: ${height}px)`) : null
  const [short, setShort] = useState(!!q?.matches)
  useEffect(() => {
    if (!q) return
    const on = () => setShort(q.matches)
    on()
    q.addEventListener('change', on)
    return () => q.removeEventListener('change', on)
  }, [])
  return short
}

function Notice({ kind, by, closed, onToggle, line }: { kind: NoticeKind; by?: ReducedBy; closed: boolean; onToggle?: (k: NoticeKind, close: boolean) => void; line?: boolean }) {
  const { title, text } = words(kind, by)
  // On a short screen (see styles.css) the card shows the one short line; a tap on it opens the whole sentence (never cut: it is either whole or one tap away).
  const [open, setOpen] = useState(false)
  const short = useShortScreen() || !!line
  // Closed: nothing stays in the editor (the person has read it); the export sheet's footer still says it before the export.
  if (closed) return null
  return (
    <div class={'dn-card detect-' + kind + (open ? ' dn-open' : '') + (line ? ' dn-line' : '')} role="status">
      <WarnLineIcon size={20} />
      <span class="dn-body" {...(short ? { role: 'button', tabIndex: 0, 'aria-expanded': open, onClick: () => setOpen(!open), onKeyDown: (e: KeyboardEvent) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); setOpen(!open) } } } : {})}>
        <strong class="dn-title">{title}</strong> <span class="dn-text">{text.startsWith(title) ? <><span class="dn-dup" aria-hidden="true">{title}</span>{text.slice(title.length)}</> : text}</span><span class="dn-short">{noticeLine(kind)}</span>
      </span>
      {onToggle && <button class="dn-close" aria-label={t('סגור')} title={t('סגור')} onClick={() => onToggle(kind, true)}><CloseIcon size={20} /></button>}
    </div>
  )
}

/** For the alert strip, where each alert is one line: the title with what to do (the line), and what happened (the text under it). */
export function noticeLine(k: NoticeKind): string {
  return k === 'reduced' ? t('זיהוי חלקי: בדוק את הפנים') : k === 'fast' ? t('זיהוי מהיר: בקהל כדאי לבדוק') : t('סלפי: פנים רחוקות עלולות לא להיטשטש')
}
export const noticeTitle = (k: NoticeKind) => words(k).title
/** The whole sentence, for the export sheet's footer. */
export const noticeText = (k: NoticeKind, by?: ReducedBy) => words(k, by).text

/** What happened, once, for the line to open to (the caveats that apply, each as it is said elsewhere). */
export function NoticeWhy({ kinds, by }: { kinds: NoticeKind[]; by?: ReducedBy }) {
  return (
    <>
      {kinds.map((k) => <p class={'small dn-why detect-' + k} style="margin:0">{k === 'reduced' ? reducedWhy(by).short : words(k).text}</p>)}
    </>
  )
}
