import type { ComponentChildren } from 'preact'
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { ChevronDownIcon, ChevronUpIcon } from './icons'

/** One alert: a line that is always there, and what it says in full (with its buttons) when it is tapped. */
export type AlertItem = {
  /** Which one it is (its row's class too: the tests and the styles name it). */
  id: string
  line: string
  body: ComponentChildren
  /** A failure or a privacy gate (a stronger color) rather than a notice. */
  strong?: boolean
  /** Never brought into view when it comes in (a pill that only moved into the strip because the keyboard came up). */
  quiet?: boolean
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
  // replaces its progress under the same id came in). A quiet one (a pill that moved into the strip), and a notice that comes in beside a privacy alert
  // (a strong one), never move the strip: they must not push a gate out of view. Nothing moves when alerts only went away.
  // Again a frame later: the strip's room (--alert-max) and the sheet settle after this render.
  const prev = useRef<string[]>([])
  const keys = items.map((a) => a.id + '|' + a.line)
  const keyStr = keys.join('\n')
  useLayoutEffect(() => {
    const old = prev.current
    prev.current = keys
    const anyStrong = items.some((a) => a.strong)
    const i = items.findIndex((a, n) => !old.includes(keys[n]) && !a.quiet && (a.strong || !anyStrong))
    if (i < 0) return
    const bring = () => {
      const s = innerRef.current
      if (!s) return
      if (i === 0) { s.scrollTop = 0; return }
      const row = s.children[i] as HTMLElement | undefined
      if (!row) return
      const sr = s.getBoundingClientRect(), rr = row.getBoundingClientRect()
      if (rr.top < sr.top - 0.5 || rr.bottom > sr.bottom + 0.5) s.scrollTop += rr.top - sr.top
    }
    bring()
    const raf = requestAnimationFrame(() => { bring() })
    return () => cancelAnimationFrame(raf)
  }, [keyStr])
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
