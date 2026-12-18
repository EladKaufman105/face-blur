import type { ComponentChildren } from 'preact'
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { gatesStayVisible, type StripBox } from '../lib/stripscroll'
import { t } from '../i18n'
import { ChevronDownIcon, ChevronUpIcon, CloseIcon, WarnLineIcon } from './icons'

/** One alert: a line that is always there, and what it says in full (with its buttons) when it is tapped. */
export type AlertItem = {
  /** Which one it is (its row's class too: the tests and the styles name it). */
  id: string
  line: string
  body: ComponentChildren
  /** Closable (the detection caveats): a close button at the line's end; closed, the row is just [chip], a line that opens it again. */
  onClose?: () => void
  closed?: { chip: string; onOpen: () => void }
  /** A failure or a privacy gate (a stronger color) rather than a notice. */
  strong?: boolean
}

/**
 * The editor's alert strip (the phone's tool sheet layout): between the timeline and the sheet, with its own room, whatever the sheet's
 * snap and the keyboard. Each alert is one line; a tap opens it (one at a time, so the strip stays short). It never folds away, and its headlines are never cut:
 * where the strip alone is taller than the room it may have (`--alert-max`), it scrolls as a whole, at a large font: these are the privacy alerts and the failures (the lost bleeps, the mask warning, the sound failure, the people background,
 * the detection notices).
 */
export function AlertStrip({ items, innerRef, kb = false }: { items: AlertItem[]; innerRef: { current: HTMLDivElement | null }; kb?: boolean }) {
  const [open, setOpen] = useState<string | null>(null)
  const ids = items.map((a) => a.id).join()
  // An alert that went away leaves nothing open.
  useEffect(() => { if (open !== null && !items.some((a) => a.id === open)) setOpen(null) }, [ids])
  // An alert that came in is brought into view: at the start when it is the first, else scrolled so that its top meets the strip's top where it is not
  // whole in view (a privacy alert behind the ones already there is never left below the fold). What came in is told by id and message (a failure that
  // replaces its progress under the same id came in). One that is not a gate does not move the strip where a gate that is in view at all would end up
  // less in view (whole or not: a move never takes any part of a gate out of view). Nothing moves when alerts only went away.
  // Again a frame later: the strip's room (--alert-max) and the sheet settle after this render.
  const prev = useRef<string[]>([])
  // The arrival still to be brought into view (kept when the alerts change again before it was).
  const pending = useRef<string | null>(null)
  const keys = items.map((a) => a.id + '|' + a.line)
  const keyStr = keys.join('\n')
  useLayoutEffect(() => {
    const old = prev.current
    prev.current = keys
    let i = items.findIndex((a, n) => !old.includes(keys[n]))
    if (i < 0 && pending.current !== null) i = keys.indexOf(pending.current)
    if (i < 0) { pending.current = null; return }
    pending.current = keys[i]
    const bring = () => {
      const s = innerRef.current
      if (!s) return
      const sr = s.getBoundingClientRect()
      const row = s.children[i] as HTMLElement | undefined
      if (!row) return
      const rr = row.getBoundingClientRect()
      const cur = s.scrollTop
      let want = cur
      if (i === 0) want = 0
      else if (rr.top < sr.top - 0.5 || rr.bottom > sr.bottom + 0.5) want = cur + (rr.top - sr.top)
      want = Math.max(0, Math.min(want, s.scrollHeight - s.clientHeight))
      const delta = want - cur
      if (delta === 0) return
      if (!items[i].strong) {
        const gates: StripBox[] = []
        for (let j = 0; j < items.length; j++) {
          if (!items[j].strong) continue
          const g = (s.children[j] as HTMLElement | undefined)?.getBoundingClientRect()
          if (g) gates.push({ top: g.top - sr.top, bottom: g.bottom - sr.top })
        }
        if (!gatesStayVisible(gates, delta, sr.height)) return
      }
      s.scrollTop = want
    }
    bring()
    const raf = requestAnimationFrame(() => { bring(); pending.current = null })
    return () => cancelAnimationFrame(raf)
  }, [keyStr])
  // The keyboard comes up: an opened text closes (the headlines stay).
  useEffect(() => { if (kb) setOpen(null) }, [kb])
  return (
    <div class="alert-strip" ref={innerRef}>
      {items.map((a) => {
        const on = open === a.id
        if (a.closed) return <div class={'alert-row closed ' + a.id} role="alert" data-open="0"><button class="alert-line alert-chip" aria-label={a.line} onClick={a.closed.onOpen}><WarnLineIcon size={16} /><span class="alert-text">{a.closed.chip}</span></button></div>
        return (
          <div class={'alert-row ' + a.id + (a.strong ? ' strong' : '') + (on ? ' open' : '') + (a.onClose ? ' closable' : '')} role="alert" data-open={on ? '1' : '0'}>
            <button class="alert-line" aria-expanded={on} aria-controls={'alert-more-' + a.id} onClick={() => setOpen(on ? null : a.id)}>
              <span class="alert-text">{a.line}</span>
              <span class="alert-chev" aria-hidden="true">{on ? <ChevronUpIcon size={18} /> : <ChevronDownIcon size={18} />}</span>
            </button>
            {a.onClose && <button class="alert-x" aria-label={t('סגור')} title={t('סגור')} onClick={a.onClose}><CloseIcon size={18} /></button>}
            {on && <div class="alert-more" id={'alert-more-' + a.id}>{a.body}</div>}
          </div>
        )
      })}
    </div>
  )
}
