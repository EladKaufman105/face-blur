import type { ComponentChildren } from 'preact'
import { useEffect, useState } from 'preact/hooks'
import { ChevronDownIcon, ChevronUpIcon } from './icons'

/** One alert: a line that is always there, and what it says in full (with its buttons) when it is tapped. */
export type AlertItem = {
  /** Which one it is (its row's class too: the tests and the styles name it). */
  id: string
  line: string
  body: ComponentChildren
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
  // The set or the order of the alerts changed (a privacy alert comes in at the top): the strip goes back to its start, so the first headline is never out of view.
  useEffect(() => { if (innerRef.current) innerRef.current.scrollTop = 0 }, [ids])
  // The keyboard comes up: an opened text closes (the headlines stay).
  useEffect(() => { if (kb) setOpen(null) }, [kb])
  return (
    <div class="alert-strip" ref={innerRef}>
      {items.map((a) => {
        const on = open === a.id
        return (
          <div class={'alert-row ' + a.id + (a.strong ? ' strong' : '') + (on ? ' open' : '')} role="alert" data-open={on ? '1' : '0'}>
            <button class="alert-line" aria-expanded={on} aria-controls={'alert-more-' + a.id} onClick={() => setOpen(on ? null : a.id)}>
              <span class="alert-text">{a.line}</span>
              <span class="alert-chev" aria-hidden="true">{on ? <ChevronUpIcon size={18} /> : <ChevronDownIcon size={18} />}</span>
            </button>
            {on && <div class="alert-more" id={'alert-more-' + a.id}>{a.body}</div>}
          </div>
        )
      })}
    </div>
  )
}
