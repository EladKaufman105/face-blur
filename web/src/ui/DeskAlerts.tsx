import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import type { ComponentChildren } from 'preact'
import { t } from '../i18n'
import { CloseIcon, WarnLineIcon } from './icons'

/** One of the computer layout's alerts: the full card, and what its low row is made of. */
export type DeskAlert = {
  id: string
  card: ComponentChildren
  /** The short title of the low row. It wraps, it is never cut. */
  title: string
  /** The whole text: under the row once it is pressed, and always there for a screen reader. */
  text: string
  action?: { label: string; cls?: string; run: () => void }
  /** Further actions, under the row once it is pressed. */
  more?: { label: string; cls?: string; run: () => void }
  onClose?: () => void
}

/** What tells a card's button from its others, in the card and in the row, the more exact first. */
const SAME = ['mask-warn-go', 'sound-retry', 'sound-drop', 'dn-close', 'dn-body', 'btn']

/**
 * The computer layout's alerts, pinned at the top of the side, outside what scrolls. One alert with room for it is its full card;
 * more than one, or a short side, are low rows as the detection notices: title, main action, X; a press opens the whole text.
 */
export function DeskAlerts({ items, low }: { items: DeskAlert[]; low: boolean }) {
  const [open, setOpen] = useState<string | null>(null)
  const box = useRef<HTMLDivElement>(null)
  // A card that turns into a row (or back) keeps the focus on the same alert's same button, not lost to the page.
  const held = useRef<{ id: string; cls: string | undefined } | null>(null)
  useEffect(() => {
    const note = (e: Event) => {
      const el = e.target as HTMLElement
      const alert = box.current?.contains(el) ? el.closest<HTMLElement>('.desk-alerts > *') : null
      const id = alert && ['tpl-run', 'lost-bleeps', 'mask-warn', 'sound-error'].find((c) => alert.classList.contains(c))
      held.current = id ? { id, cls: SAME.find((c) => el.classList.contains(c)) } : null
    }
    addEventListener('focusin', note, true)
    addEventListener('pointerdown', note, true)
    return () => { removeEventListener('focusin', note, true); removeEventListener('pointerdown', note, true) }
  }, [])
  const ids = items.map((a) => a.id).join()
  useLayoutEffect(() => {
    const was = held.current
    if (!was || (document.activeElement && document.activeElement !== document.body)) return
    const alert = box.current?.querySelector<HTMLElement>(':scope > .' + was.id)
    const to = (was.cls ? alert?.querySelector<HTMLElement>('.' + was.cls) : null) ?? alert?.querySelector<HTMLElement>('button')
    to?.focus({ preventScroll: true })
  }, [low, ids])
  // An opened row's text is cut down (it scrolls) before any other alert is pushed out of view; and where the rows themselves cannot all be
  // in view (a very short side), a line at the bottom says there are more.
  const [more, setMore] = useState(false)
  useLayoutEffect(() => {
    const el = box.current
    if (!el) return
    // (Only the alerts count: the "More" line itself is not something out of view.)
    const over = () => {
      const last = [...el.children].filter((c) => !c.classList.contains('desk-more')).pop()
      return last ? last.getBoundingClientRect().bottom - el.getBoundingClientRect().bottom : 0
    }
    const fit = () => {
      const text = el.querySelector<HTMLElement>('.dn-more .dn-text')
      if (text) {
        text.style.maxHeight = ''
        const by = over() + el.scrollTop
        if (by > 0) text.style.maxHeight = Math.max(18, text.clientHeight - by) + 'px'
      }
      setMore(over() > 2)
    }
    fit()
    const ro = new ResizeObserver(fit)
    ro.observe(el)
    for (const c of el.children) ro.observe(c)
    el.addEventListener('scroll', fit)
    return () => { ro.disconnect(); el.removeEventListener('scroll', fit) }
  }, [low, ids, open])
  // "More": the first alert that is not whole takes the focus, which brings it into view (the line itself may go then, and would take the focus with it).
  const next = () => {
    const el = box.current
    if (!el) return
    const end = el.getBoundingClientRect().bottom
    const cut = [...el.children].find((c) => !c.classList.contains('desk-more') && c.getBoundingClientRect().bottom > end - 24)
    cut?.scrollIntoView({ block: 'nearest' })
    cut?.querySelector<HTMLElement>('button.btn, button')?.focus({ preventScroll: true })
  }
  return (
    <div class={'desk-alerts' + (low ? ' low' : '')} ref={box}>
      {items.map((a) => !low ? a.card : (
        <div key={a.id} class={'dn-card ' + a.id + (open === a.id ? ' dn-open' : '')} role={a.id === 'tpl-run' ? 'status' : 'alert'}>
          <WarnLineIcon size={18} />
          <button class="dn-body" aria-expanded={open === a.id} onClick={() => setOpen(open === a.id ? null : a.id)}>
            <strong class="dn-title">{a.title}</strong>
          </button>
          {a.action && <button class={'btn tonal small-btn ' + (a.action.cls ?? '')} onClick={a.action.run}>{a.action.label}</button>}
          {a.onClose && <button class="dn-close" aria-label={t('סגור')} title={t('סגור')} onClick={a.onClose}><CloseIcon size={18} /></button>}
          {/* (Closed, the text is out of sight only: a screen reader has it with the alert.) */}
          <div class={open === a.id ? 'dn-more' : 'dn-dup'}>
            {open === a.id && a.more && <button class={'btn ghost small-btn ' + (a.more.cls ?? '')} onClick={a.more.run}>{a.more.label}</button>}
            <span class="dn-text">{a.text}</span>
          </div>
        </div>
      ))}
      {more && <button class="desk-more" onClick={next}>{t('עוד')} ↓</button>}
    </div>
  )
}
