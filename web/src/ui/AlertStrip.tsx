import type { ComponentChildren } from 'preact'
import { useEffect, useLayoutEffect, useRef, useState } from 'preact/hooks'
import { gatesStayVisible, nextQueue, pickBring, pushedOut, type StripBox } from '../lib/stripscroll'
import { t } from '../i18n'
import { ChevronDownIcon, ChevronUpIcon, CloseIcon } from './icons'

/** One alert: a line that is always there, and what it says in full (with its buttons) when it is tapped. */
export type AlertItem = {
  /** Which one it is (its row's class too: the tests and the styles name it). */
  id: string
  line: string
  body: ComponentChildren
  /** Closable (the detection caveats): a close button at the line's end; closed, the row is gone (the export sheet repeats the caveat). */
  onClose?: () => void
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
  // less in view (whole or not: a move never takes any part of a gate out of view). Of the arrivals still waiting a gate goes first, and a gate that waits
  // is kept when a plain alert comes in before its turn. When alerts only go away, nothing moves, except that a gate that an arriving gate had pushed
  // out of view is brought back (as the app does); a finger on the strip clears that.
  // Again a frame later: the strip's room (--alert-max) and the sheet settle after this render.
  const prev = useRef<string[]>([])
  // The arrivals still to be brought into view (kept when the alerts change again before they were).
  const pending = useRef<string[]>([])
  // The gates that the arrival of another gate pushed out of view (by key).
  const displaced = useRef<Set<string>>(new Set())
  const keys = items.map((a) => a.id + '|' + a.line)
  const keyStr = keys.join('\n')
  useLayoutEffect(() => {
    const old = prev.current
    prev.current = keys
    for (const k of [...displaced.current]) if (!keys.includes(k)) displaced.current.delete(k)
    const strong = items.map((a) => !!a.strong)
    const queue = nextQueue(pending.current, old, keys, strong, displaced.current)
    pending.current = queue
    if (queue.length === 0) return
    const bring = () => {
      const i = pickBring(pending.current.map((k) => keys.indexOf(k)), strong)
      const s = innerRef.current
      if (i < 0 || !s) return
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
      const boxes: (StripBox | null)[] = items.map((a, j) => {
        if (!a.strong) return null
        const g = (s.children[j] as HTMLElement | undefined)?.getBoundingClientRect()
        return g ? { top: g.top - sr.top, bottom: g.bottom - sr.top } : null
      })
      if (!items[i].strong) {
        if (!gatesStayVisible(boxes.filter((g): g is StripBox => !!g), delta, sr.height)) return
      } else {
        for (const j of pushedOut(boxes, i, delta, sr.height)) displaced.current.add(keys[j])
      }
      s.scrollTop = want
    }
    bring()
    const raf = requestAnimationFrame(() => {
      bring()
      for (const k of pending.current) displaced.current.delete(k)
      pending.current = []
    })
    return () => cancelAnimationFrame(raf)
  }, [keyStr])
  // A headline taller than the room the strip has (a large font on a short screen with the keyboard up) could never be seen whole, whatever the scroll: the strip then
  // takes a smaller font for its headlines (data-tight) so that each fits; the text stays whole and the strip still scrolls where the rows together are taller.
  useLayoutEffect(() => {
    const s = innerRef.current
    if (!s) return
    const fit = () => {
      s.removeAttribute('data-tight')
      const room = s.clientHeight
      if (room > 0 && [...s.querySelectorAll('.alert-line')].some((l) => (l as HTMLElement).offsetHeight > room + 0.5)) s.setAttribute('data-tight', '1')
    }
    fit()
    // (The strip's room (--alert-max) settles a frame after this render, and again as the keyboard's size arrives.)
    const raf = requestAnimationFrame(fit)
    const timer = setTimeout(fit, 350)
    addEventListener('resize', fit)
    // (A headline's size changes with the font (the phone's text size) too: watched, and the same answer comes out twice, so it does not loop.)
    const ro = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(fit)
    ro?.observe(s)
    s.querySelectorAll('.alert-line').forEach((l) => ro?.observe(l))
    return () => { cancelAnimationFrame(raf); clearTimeout(timer); removeEventListener('resize', fit); ro?.disconnect() }
  }, [keyStr, open, kb])
  // The keyboard comes up: an opened text closes (the headlines stay).
  useEffect(() => { if (kb) setOpen(null) }, [kb])
  return (
    <div class="alert-strip" ref={innerRef} onTouchStart={() => displaced.current.clear()} onWheel={() => displaced.current.clear()}>
      {items.map((a) => {
        const on = open === a.id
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
