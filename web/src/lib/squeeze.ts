import { useEffect } from 'preact/hooks'

/** How many steps of squeezing the old phone layout can take (see styles.css, `data-squeeze`). */
export const MAX_SQUEEZE = 3

/** The editor's alert cards (the same names the stylesheet's `:has()` rules use). */
const CARDS = '.side > .sound-error, .side > .tpl-run, .side > .lost-bleeps, .side > .mask-warn'

/**
 * The phone editor's alert cards (bleeps lost, a subtitle that may show a bleeped word, a failed sound step: privacy) must be in view whatever the text size.
 * The CSS closes what it can by the screen's height; with a large text (the phone's own setting) the cards grow past what any fixed number covers, and the
 * page would scroll with a card or the bar of groups below the screen. While the cards are up and the page is taller than the screen this sets
 * `data-squeeze` on the editor, one step more each time the page still scrolls (the timeline, the panel and the video give up their minimum, in that order),
 * until it fits or the steps are used. A new screen size, a new card, the panel opening or the cards going away starts again from none.
 * It reads the DOM (not the app's state), so it covers whatever puts a card in the side.
 */
export function useSqueeze(ref: { current: HTMLElement | null }, enabled: boolean) {
  useEffect(() => {
    const ed = ref.current
    if (!ed) return
    if (!enabled) { ed.removeAttribute('data-squeeze'); return }
    let raf = 0
    const run = () => {
      let level = 0
      ed.removeAttribute('data-squeeze')
      if (ed.querySelector(CARDS)) {
        const d = document.documentElement
        while (d.scrollHeight > innerHeight + 1 && level < MAX_SQUEEZE) { level++; ed.setAttribute('data-squeeze', String(level)) }
      }
    }
    const later = () => { cancelAnimationFrame(raf); raf = requestAnimationFrame(run) }
    run()
    const mo = typeof MutationObserver === 'undefined' ? null : new MutationObserver(later)
    mo?.observe(ed, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'hidden'] })
    addEventListener('resize', later)
    document.fonts?.ready.then(later, () => {})
    return () => { cancelAnimationFrame(raf); mo?.disconnect(); removeEventListener('resize', later); ed.removeAttribute('data-squeeze') }
  }, [enabled])
}
