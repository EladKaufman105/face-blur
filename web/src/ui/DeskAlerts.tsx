import { useState } from 'preact/hooks'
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

/**
 * The computer layout's alerts, pinned at the top of the side, outside what scrolls. One alert with room for it is its full card;
 * more than one, or a short side, are low rows as the detection notices: title, main action, X; a press opens the whole text.
 */
export function DeskAlerts({ items, low }: { items: DeskAlert[]; low: boolean }) {
  const [open, setOpen] = useState<string | null>(null)
  return (
    <div class={'desk-alerts' + (low ? ' low' : '')}>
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
            <span class="dn-text">{a.text}</span>
            {open === a.id && a.more && <button class={'btn ghost small-btn ' + (a.more.cls ?? '')} onClick={a.more.run}>{a.more.label}</button>}
          </div>
        </div>
      ))}
    </div>
  )
}
