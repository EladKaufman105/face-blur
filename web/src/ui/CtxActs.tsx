import { useLayoutEffect, useRef } from 'preact/hooks'
import type { ComponentChildren } from 'preact'

/** The least width (px) of one action of a context bar when its CSS says nothing (--act-base): its label (12 px, one line) fits whole. */
const BASE_DEFAULT = 80

/**
 * The actions of a context bar (a selected subtitle, blur, cut): equal-width buttons in one row. Where they all fit, they share the row equally; where they do not, the row
 * scrolls, and it says so: the buttons are sized so that the next one shows partly at the edge, the edge fades where more is hidden, and a swipe stops at a button (scroll snap).
 */
export function CtxActs({ children }: { children: ComponentChildren }) {
  const ref = useRef<HTMLDivElement>(null)
  const run = useRef<() => void>(() => {})
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const rtl = () => getComputedStyle(el).direction === 'rtl'
    const edges = () => {
      const max = el.scrollWidth - el.clientWidth
      const sl = el.scrollLeft
      const left = max > 1 && sl > 1 + (rtl() ? -max : 0)
      const right = max > 1 && sl < max - 1 - (rtl() ? max : 0)
      el.toggleAttribute('data-fade-left', left)
      el.toggleAttribute('data-fade-right', right)
    }
    const size = () => {
      el.style.removeProperty('--act-w')
      const n = el.querySelectorAll(':scope > .ctx-act').length
      // (A slider in the row, as the blur's size, scrolls with the buttons: it takes no room off them.)
      const BASE = parseFloat(getComputedStyle(el).getPropertyValue('--act-base')) || BASE_DEFAULT
      const avail = el.clientWidth
      const slider = [...el.children].filter((c) => !c.classList.contains('ctx-act')).reduce((a, c) => a + (c as HTMLElement).offsetWidth, 0)
      if (n && n * BASE + slider > avail + 0.5) {
        // Too many for the row: a whole number of buttons and a bit of the next one.
        const v = Math.max(1, Math.floor(avail / BASE - 0.55)) + 0.55
        el.style.setProperty('--act-w', `${Math.max(BASE, avail / v).toFixed(2)}px`)
      }
      edges()
    }
    run.current = size
    size()
    el.addEventListener('scroll', edges, { passive: true })
    const ro = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(size)
    ro?.observe(el)
    return () => { el.removeEventListener('scroll', edges); ro?.disconnect() }
  }, [])
  // The buttons may change with every render (a Merge that comes or goes): measured again, with no new listeners.
  useLayoutEffect(() => { run.current() })
  return <div class="ctx-acts" ref={ref}>{children}</div>
}
