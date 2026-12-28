// The length of a subtitle in one row (the app's SplitControls): the unit (words or characters) behind a small menu, then "whole
// sentence" and the lengths, scrolling sideways. The unit only changes which lengths are listed: a length re-cuts, the unit doesn't.
import { useLayoutEffect, useRef, useState } from 'preact/hooks'
import { t } from '../i18n'
import { CheckIcon, ChevronDownIcon } from './icons'

export type Split = { words: number; chars: number }
const WORDS = [1, 2, 3, 4, 5, 6, 8]
const CHARS = [10, 15, 20, 25, 32, 42]
/** The faded width at an edge with more beyond it (.split-row's mask). */
const FADE = 16

const nameOf = (rule: Split) => rule.chars ? t('עד %d תווים', rule.chars) : !rule.words ? t('משפט שלם') : rule.words === 1 ? t('עד מילה אחת') : t('עד %d מילים', rule.words)

export function SplitLength({ split, onPick, byChars, onByChars }: { split: Split; onPick: (rule: Split) => void; byChars: boolean; onByChars: (chars: boolean) => void }) {
  const [open, setOpen] = useState(false)
  const unit = useRef<HTMLButtonElement>(null)
  const row = useRef<HTMLDivElement>(null)
  const rules: Split[] = [{ words: 0, chars: 0 }, ...(byChars ? CHARS.map((chars) => ({ words: 0, chars })) : WORDS.map((words) => ({ words, chars: 0 })))]

  // The chosen length is in view when the row appears (also when its hidden panel shows) and when the unit changes; choosing moves nothing.
  useLayoutEffect(() => {
    const el = row.current!
    let width = 0
    const fades = () => {
      const max = el.scrollWidth - el.clientWidth, at = Math.abs(el.scrollLeft)
      const rtl = getComputedStyle(el).direction === 'rtl'
      const before = at > 1, after = at < max - 1
      el.style.setProperty('--fl', (rtl ? after : before) ? `${FADE}px` : '0px')
      el.style.setProperty('--fr', (rtl ? before : after) ? `${FADE}px` : '0px')
    }
    // The row's edge cuts a number (at 0.4 to 0.75 of it), to show there is more to scroll to: the numbers widen only as much as that needs (as the app's).
    const peek = () => {
      el.style.removeProperty('--num')
      const chips = [...el.querySelectorAll<HTMLElement>('.chip')]
      const gap = parseFloat(getComputedStyle(el).columnGap) || 0
      const least = Math.max(...chips.slice(1).map((c) => c.getBoundingClientRect().width))
      const room = el.clientWidth - chips[0].getBoundingClientRect().width - gap
      const whole = Math.max(0, Math.floor((room - least * 0.4) / (least + gap)))
      // (With room for hardly one, that one is cut nearer its end, so that it isn't too wide.)
      const num = Math.max(least, (room - gap * whole) / (whole + (whole ? 0.75 : 0.85)))
      el.style.setProperty('--num', `${num}px`)
    }
    const show = () => {
      if (el.clientWidth === width) return
      const appeared = width === 0
      width = el.clientWidth
      if (width) peek()
      if (appeared && width) {
        const chip = el.querySelector('.chip.on')
        const box = el.getBoundingClientRect(), k = chip?.getBoundingClientRect()
        if (!k) el.scrollLeft = 0
        else if (k.left < box.left + FADE || k.right > box.right - FADE) el.scrollLeft += (k.left + k.right) / 2 - (box.left + box.right) / 2
      }
      fades()
    }
    el.scrollLeft = 0
    show()
    const seen = new ResizeObserver(show)
    seen.observe(el)
    el.addEventListener('scroll', fades, { passive: true })
    return () => { seen.disconnect(); el.removeEventListener('scroll', fades) }
  }, [byChars])

  // The menu closes with a tap outside it, and with Escape (which then does nothing else).
  useLayoutEffect(() => {
    if (!open) return
    const away = (e: PointerEvent) => { if (!(e.target as Element | null)?.closest('.unit-menu, .split-unit')) setOpen(false) }
    const esc = (e: KeyboardEvent) => { if (e.key === 'Escape') { e.stopPropagation(); setOpen(false); unit.current?.focus({ preventScroll: true }) } }
    document.addEventListener('pointerdown', away, true)
    document.addEventListener('keydown', esc, true)
    return () => { document.removeEventListener('pointerdown', away, true); document.removeEventListener('keydown', esc, true) }
  }, [open])

  const name = byChars ? t('תווים') : t('מילים')
  return (
    <div class="split-cues" role="group" aria-label={t('חלוקת הכתוביות')}>
      <div class="split-pick">
        <button type="button" ref={unit} class="split-unit" aria-haspopup="menu" aria-expanded={open} aria-label={`${t('חלוקת הכתוביות')}: ${name}`} onClick={() => setOpen(!open)}>
          {/* Both names, one unseen: the button is as wide for either. */}
          <span class="split-unit-names"><span class={byChars ? 'unseen' : ''}>{t('מילים')}</span><span class={byChars ? '' : 'unseen'}>{t('תווים')}</span></span>
          <ChevronDownIcon size={18} />
        </button>
        {open && (
          <div class="top-menu unit-menu" role="menu">
            {([[false, 'מילים'], [true, 'תווים']] as const).map(([chars, label]) => (
              <button type="button" class="menu-item" role="menuitemradio" data-unit={chars ? 'chars' : 'words'} aria-checked={byChars === chars}
                onClick={() => { setOpen(false); onByChars(chars); unit.current?.focus({ preventScroll: true }) }}>
                <span class="grow">{t(label)}</span>{byChars === chars && <CheckIcon size={18} />}
              </button>
            ))}
          </div>
        )}
      </div>
      <div class="split-row" ref={row} role="group" aria-label={t('חלוקת הכתוביות')}>
        {rules.map((rule) => {
          const on = split.words === rule.words && split.chars === rule.chars
          const n = rule.words || rule.chars
          return (
            <button type="button" key={`${rule.words}.${rule.chars}`} class={'chip' + (n ? ' num' : '') + (on ? ' on' : '')} data-split={`${rule.words}.${rule.chars}`} aria-pressed={on} aria-label={nameOf(rule)} onClick={() => onPick(rule)}>
              {n ? <bdi dir="ltr">{n}</bdi> : t('משפט שלם')}
            </button>
          )
        })}
      </div>
    </div>
  )
}
