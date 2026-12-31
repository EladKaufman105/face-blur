// The app's questions and messages (the app's ui/AskSheet.kt): a sheet from the bottom (centred on a wide screen) with a title,
// text and real buttons. The answer that leaves is at the start and gets the focus; Escape and a tap outside are that answer too.
import type { ComponentChildren } from 'preact'
import { createPortal } from 'preact/compat'
import { useEffect, useId, useLayoutEffect, useRef, useState } from 'preact/hooks'

/**
 * For this long after a question opens a press answers nothing: nobody has read it yet, and the second tap of a double tap that opened
 * it is not an answer. By when the finger (or button) went down, however long it then stays.
 */
const FRESH_MS = 500

// The pointers that are down now: a question that opens under a finger must not take that finger's click.
const fingers = new Set<number>()
addEventListener('pointerdown', (e: PointerEvent) => { if (e.isPrimary) fingers.clear(); fingers.add(e.pointerId) }, true)
for (const type of ['pointerup', 'pointercancel']) addEventListener(type, (e) => fingers.delete((e as PointerEvent).pointerId), true)

export type Answer = {
  text: string
  /** A class of its own (the tests', and the caller's styles). */
  cls?: string
  onClick: () => void
  disabled?: boolean
  /** A file to download: the answer is a link. */
  href?: string
  download?: string
}

export function AskSheet(p: {
  title?: string
  /** The dialog's name where there is no [title]. */
  label?: string
  text?: ComponentChildren
  children?: ComponentChildren
  cls?: string
  backCls?: string
  /** Changes nothing and closes. Alone, it is a message's one button. */
  leave: Answer
  /** Goes on; [danger]: it takes something away, and is filled red. */
  go?: Answer
  danger?: boolean
  /** A third answer that throws changes away. */
  discard?: Answer
  /** Escape and a tap outside; [leave]'s when not given. */
  onDismiss?: () => void
}) {
  const box = useRef<HTMLDivElement>(null)
  const back = useRef<HTMLDivElement>(null)
  const id = useId()
  const busy = useRef(new Set<string>())
  // A double tap answers once: the same answer again before the sheet is gone does nothing. (Another answer works at once:
  // some leave the sheet open, as copying the crash report does.)
  // The first moments of a question ([FRESH_MS]): no press that starts then, or started before the question was there, answers it or
  // closes it from outside. One limit, FRESH_MS: a pointer's click counts if this sheet saw it go down late
  // enough; one with no pointerdown (some assistive tools) if the question is old enough and opened with no finger down. Meanwhile the sheet also takes
  // no pointer by the CSS (.ask-fresh; nothing looks different). The keyboard (a click with no pointer: detail 0) answers at once.
  const [fresh, setFresh] = useState(true)
  const opened = useRef(0)
  const down = useRef<number | null>(null)
  const held = useRef(false)
  useLayoutEffect(() => {
    opened.current = performance.now()
    down.current = null
    held.current = fingers.size > 0
    setFresh(true)
    const h = setTimeout(() => setFresh(false), FRESH_MS)
    return () => clearTimeout(h)
  }, [p.cls, p.title])
  const tooSoon = (e?: Event) => {
    if (!e || !((e as MouseEvent).detail > 0)) return false
    if (down.current === null && held.current) return true
    return (down.current ?? e.timeStamp) - opened.current < FRESH_MS
  }
  const once = (key: string, f: () => void) => (e?: Event) => {
    if (tooSoon(e)) { e!.preventDefault(); return }
    if (busy.current.has(key)) { e?.preventDefault(); return }
    busy.current.add(key)
    setTimeout(() => { busy.current.delete(key) }, 300)
    f()
  }
  // An early press does not tick a checkbox either (by its label too): the same limit as the answers.
  const early = (e: MouseEvent) => {
    const t = e.target as Element
    const tick = t.closest('label')?.querySelector('input[type=checkbox]') ?? t.closest('input[type=checkbox]')
    if (tick && tooSoon(e)) e.preventDefault()
  }
  const dismiss = useRef(p.onDismiss ?? p.leave.onClick)
  dismiss.current = p.onDismiss ?? p.leave.onClick
  useLayoutEffect(() => {
    const from = document.activeElement
    const sheet = box.current!
    // The focus: a field to type in, else the answer that leaves (never a checkbox, and never the answer that goes on).
    if (!sheet.contains(document.activeElement)) (sheet.querySelector<HTMLElement>('input:not([type=checkbox], [type=radio]), textarea') ?? sheet.querySelector<HTMLElement>('.ask-leave'))?.focus({ preventScroll: true })
    const key = (e: KeyboardEvent) => {
      // The top question alone answers the keys.
      const all = document.querySelectorAll('.ask-back')
      if (all[all.length - 1] !== back.current) return
      // A key still held from opening the question (or from the answer before) does nothing; in a field a held space types on.
      const typing = e.key === ' ' && (e.target as Element).matches?.('input:not([type=checkbox], [type=radio]), textarea') && back.current!.contains(e.target as Node)
      if (e.repeat && !typing && (e.key === 'Enter' || e.key === ' ' || e.key === 'Escape')) { e.stopPropagation(); e.preventDefault(); return }
      // No key reaches what is under the question (the editor's shortcuts): one from outside the sheet stops here, one from inside it
      // at the backdrop below.
      if (!back.current!.contains(e.target as Node)) e.stopPropagation()
      if (e.key === 'Escape') { e.stopPropagation(); e.preventDefault(); once('dismiss', () => dismiss.current())() }
      else if (e.key === 'Tab') {
        const list = [...sheet.querySelectorAll<HTMLElement>('button:not(:disabled), a[href], input, summary')]
        if (!list.length) return
        const i = list.indexOf(document.activeElement as HTMLElement)
        if (e.shiftKey && i <= 0) { e.preventDefault(); list[list.length - 1].focus() }
        else if (!e.shiftKey && (i < 0 || i === list.length - 1)) { e.preventDefault(); list[0].focus() }
      }
    }
    const under = back.current!
    const stop = (e: Event) => e.stopPropagation()
    under.addEventListener('keydown', stop)
    addEventListener('keydown', key, true)
    return () => {
      under.removeEventListener('keydown', stop)
      removeEventListener('keydown', key, true)
      if (from instanceof HTMLElement && from.isConnected) { try { from.focus({ preventScroll: true }) } catch {} }
    }
  }, [])
  // Over the keyboard, where the page itself does not shrink for it (Safari).
  useEffect(() => {
    const vv = window.visualViewport
    if (!vv) return
    const place = () => { if (back.current) back.current.style.bottom = Math.max(0, innerHeight - vv.height - vv.offsetTop) + 'px' }
    place()
    vv.addEventListener('resize', place)
    vv.addEventListener('scroll', place)
    return () => { vv.removeEventListener('resize', place); vv.removeEventListener('scroll', place) }
  }, [])
  // A click on the backdrop that is inside the sheet's box was aimed at the sheet, while it took no pointer: not a way out.
  const outside = (e: MouseEvent) => {
    const r = box.current!.getBoundingClientRect()
    return !(e.detail > 0 && e.clientX >= r.left && e.clientX <= r.right && e.clientY >= r.top && e.clientY <= r.bottom)
  }
  const button = (a: Answer, cls: string) =>
    a.href !== undefined ? (
      <a class={`btn ${cls} ${a.cls ?? ''}`} href={a.href} download={a.download} onClick={once(cls, a.onClick)}>{a.text}</a>
    ) : (
      <button type="button" class={`btn ${cls} ${a.cls ?? ''}`} disabled={a.disabled} onClick={once(cls, a.onClick)}>{a.text}</button>
    )
  return createPortal(
    <div class={'sheet-back ask-back ' + (fresh ? 'ask-fresh ' : '') + (p.backCls ?? '')} ref={back} onPointerDownCapture={(e) => { if (e.isPrimary) down.current = e.timeStamp }} onClick={(e) => { if (e.target === e.currentTarget && outside(e)) once('dismiss', () => dismiss.current())(e) }}>
      <div class={'sheet ask ' + (p.cls ?? '')} ref={box} onClickCapture={early} role="alertdialog" aria-modal="true" aria-labelledby={p.title ? id + 't' : undefined} aria-label={p.title ? undefined : p.label} aria-describedby={p.text ? id + 'x' : undefined}>
        {p.title && <h2 class="sheet-title" id={id + 't'}>{p.title}</h2>}
        <div class="sheet-body">
          {p.text && <p class="ask-text" id={id + 'x'}>{p.text}</p>}
          {p.children}
        </div>
        <div class="answers">
          {button(p.leave, 'tonal ask-leave')}
          {p.discard && button(p.discard, 'tonal danger ask-discard')}
          {p.go && button(p.go, (p.danger ? 'danger-btn' : 'primary') + ' ask-go')}
        </div>
      </div>
    </div>,
    document.body,
  )
}
