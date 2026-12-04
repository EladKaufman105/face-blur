import { useEffect } from 'preact/hooks'
import { lang, t } from '../i18n'
import { gateShown, watchOrientation } from '../lib/orient'

/**
 * "Turn your phone": a phone held sideways, with the full-screen preview closed, sees only this screen. It covers every screen of the app
 * (home, ready, editor, export), so the layout is one and the same: nothing is unmounted, a dialog stays open under it, and turning back
 * continues where the user was. Playback is paused while it shows.
 */
export function RotateGate() {
  useEffect(watchOrientation, [])
  const on = gateShown.value
  useEffect(() => {
    if (!on) return
    document.querySelectorAll('video, audio').forEach((m) => { try { (m as HTMLMediaElement).pause() } catch {} })
    // The rest of the page can't be reached (by touch, keyboard or screen reader) while the screen shows.
    const rest = [...document.body.children].filter((e) => e.id !== 'rotate-root' && e.tagName !== 'SCRIPT') as HTMLElement[]
    const was = rest.map((e) => e.inert)
    // Where the focus was, to be given back when the screen goes (the page's inert state drops it).
    const focused = document.activeElement instanceof HTMLElement && document.activeElement !== document.body ? document.activeElement : null
    rest.forEach((e) => { e.inert = true })
    // A hardware keyboard must not act on the editor under the screen (Space, J K L, the arrows, Delete...).
    const stop = (e: KeyboardEvent) => { e.stopImmediatePropagation(); e.preventDefault() }
    window.addEventListener('keydown', stop, true)
    return () => {
      window.removeEventListener('keydown', stop, true)
      rest.forEach((e, i) => { e.inert = was[i] })
      // Only if nothing took the focus meanwhile and the element is still on the page (and can take it).
      if (focused?.isConnected && (!document.activeElement || document.activeElement === document.body)) { try { focused.focus({ preventScroll: true }) } catch {} }
    }
  }, [on])
  if (!on) return null
  return (
    <div class="rotate-gate" role="alertdialog" aria-modal="true" aria-live="assertive" aria-labelledby="rg-he">
      <svg viewBox="0 0 48 48" width="72" height="72" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <rect x="15" y="4" width="18" height="32" rx="3" />
        <path d="M22 31h4" />
        <path d="M8 26c1 7 7 13 15 14" />
        <path d="M19 36l4 4-4 4" />
      </svg>
      <div id="rg-he" class="rg-he">{t('סובב את הטלפון לאורך כדי לערוך')}</div>
      <div class="rg-en" lang={lang.value === 'en' ? 'he' : 'en'} dir={lang.value === 'en' ? 'rtl' : 'ltr'}>{lang.value === 'en' ? 'סובב את הטלפון לאורך כדי לערוך' : 'Rotate your phone to portrait to edit'}</div>
    </div>
  )
}
