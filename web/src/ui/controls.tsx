// The controls of the tool menus (the app's ui/MenuControls.kt); their looks are in styles.css.
import type { ComponentChildren } from 'preact'
import { WarnLineIcon } from './icons'

const fitted = new WeakSet<HTMLElement>()

/**
 * The ref of every `.seg`: segments are one row while each name fits its share on one line. Where one doesn't
 * (a longer language, large text, a narrow screen), `data-wrap` makes them chips that wrap: a name is never cut.
 */
export function fitSeg(el: HTMLElement | null) {
  if (!el || fitted.has(el) || typeof ResizeObserver === 'undefined') return
  fitted.add(el)
  let frame = 0
  const fit = () => {
    frame = 0
    el.removeAttribute('data-wrap')
    if (!el.clientWidth) return // not shown (a closed fold): measured when it is
    el.setAttribute('data-measure', '')
    const cells = [...el.children] as HTMLElement[]
    const css = getComputedStyle(el)
    // Equal shares; `data-fit="sum"`: each cell as wide as its own name needs.
    const widths = cells.map((c) => c.offsetWidth)
    const names = el.dataset.fit === 'sum' ? widths.reduce((a, b) => a + b, 0) : Math.max(0, ...widths) * widths.length
    const need = names + (parseFloat(css.columnGap) || 0) * (cells.length - 1) +
      (parseFloat(css.paddingLeft) || 0) + (parseFloat(css.paddingRight) || 0)
    el.removeAttribute('data-measure')
    if (need > el.clientWidth + 1) el.setAttribute('data-wrap', '')
  }
  // In the next frame: a change of the height inside the observer's own call is a "loop" error.
  const later = () => { frame ||= requestAnimationFrame(fit) }
  new ResizeObserver(later).observe(el)
  // Another language, or a second line that arrives (the export's sizes).
  new MutationObserver(later).observe(el, { childList: true, characterData: true, subtree: true })
  void document.fonts?.ready.then(later)
}

/** A control's name at the start and its value in words at the end of the same line, the slider (the children) under them. */
export function AmountRow({ label, value, valueClass, cls, action, children }: { label: string; value?: ComponentChildren; valueClass?: string; cls?: string; action?: ComponentChildren; children: ComponentChildren }) {
  return (
    <div class={'slider-row amount ' + (cls ?? '')}>
      <div class="amount-head">
        <span class="amount-name">{label}</span>
        {value !== undefined && <span class={'amount-value ' + (valueClass ?? '')}>{value}</span>}
        {action}
      </div>
      {children}
    </div>
  )
}

/** A row with a title, a line under it and a switch. The whole row is the switch. */
export function SwitchRow({ title, text, on, disabled, onChange, cls, inputClass }: { title: ComponentChildren; text?: ComponentChildren; on: boolean; disabled?: boolean; onChange: (on: boolean) => void; cls?: string; inputClass?: string }) {
  return (
    <label class={'row switch-row ' + (cls ?? '')} style={disabled ? 'opacity:0.6' : 'cursor:pointer'}>
      <div class="grow">
        <strong class="small-title">{title}</strong>
        {text && <div class="small muted">{text}</div>}
      </div>
      <span class="switch">
        <input type="checkbox" class={inputClass} checked={on} disabled={disabled} onChange={(e) => onChange((e.currentTarget as HTMLInputElement).checked)} />
        <span />
      </span>
    </label>
  )
}

/** Check this: something the result may miss or may show. Always in view where it applies. */
export function WarnBox({ cls, children }: { cls?: string; children: ComponentChildren }) {
  return (
    <span class={'warnb ' + (cls ?? '')} role="note">
      <WarnLineIcon size={20} />
      <span>{children}</span>
    </span>
  )
}
