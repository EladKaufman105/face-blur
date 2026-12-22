import { computed, signal } from '@preact/signals'

// A phone is upright only (as the app is), except in the full-screen preview.
// - The manifest has no "orientation" (a tablet stays free to turn); an installed web app on a phone is locked upright by the page (below).
// - The full-screen preview asks the browser to let the phone turn (screen.orientation.lock('any')), and to go back to portrait on leaving.
// - Everywhere else a phone held sideways gets the "turn your phone" screen (RotateGate in ui/RotateGate.tsx), over everything: nothing unmounts.
// Plain browser tabs and iOS reject the lock calls, so every call is in try/catch.

/** The full-screen preview is open (set by the editor). */
export const fullOpen = signal(false)

/** A phone (the short side under 500 CSS px, a coarse pointer) held sideways. A tablet or a computer is never one. */
export const phoneSideways = signal(false)

/** The "turn your phone" screen is showing (it covers every screen of the app: what it covers is paused, silent and out of reach). */
export const gateShown = computed(() => phoneSideways.value && !fullOpen.value)

const sideways = (): boolean => {
  // The device's orientation, not the page's shape: an on-screen keyboard shrinks the page's height, and an upright phone must not look sideways.
  const o = (screen as any).orientation?.type
  if (typeof o === 'string') return o.startsWith('landscape')
  const w = (window as any).orientation
  if (typeof w === 'number') return Math.abs(w) === 90
  return window.innerWidth > window.innerHeight
}

/**
 * The device is a phone: the short side of its SCREEN (not the window: a tablet in Split View or Slide Over, an unfolded foldable in split and a snapped touch desktop have narrow windows)
 * under 500 CSS px, a coarse pointer, and a main pointer that is coarse or can't hover (a touch laptop with high display scaling has a short screen and a touch screen, but its main pointer hovers).
 */
export const isPhone = (): boolean => {
  try {
    const short = screen.width && screen.height ? Math.min(screen.width, screen.height) : Math.min(window.innerWidth, window.innerHeight)
    return matchMedia('(any-pointer: coarse)').matches && (matchMedia('(pointer: coarse)').matches || matchMedia('(hover: none)').matches) && short < 500
  } catch { return false }
}

/** Any native full screen is open (the preview's own, the result video's, iOS's video player): the browser turns the phone itself there. */
export const nativeFull = (): boolean => {
  try {
    const d = document as any
    if (d.fullscreenElement || d.webkitFullscreenElement) return true
    return [...document.querySelectorAll('video')].some((v: any) => v.webkitDisplayingFullscreen)
  } catch { return false }
}

export const measure = (): boolean => isPhone() && sideways() && !nativeFull()

let started = false
export function watchOrientation() {
  if (started) return
  started = true
  const update = () => { const v = measure(); if (v !== phoneSideways.value) phoneSideways.value = v }
  update()
  addEventListener('resize', update)
  addEventListener('orientationchange', update)
  for (const e of ['fullscreenchange', 'webkitfullscreenchange']) document.addEventListener(e, update)
  // iOS's video player: the events don't bubble, so they are caught on the way down.
  for (const e of ['webkitbeginfullscreen', 'webkitendfullscreen']) document.addEventListener(e, update, true)
  try { (screen as any).orientation?.addEventListener?.('change', update) } catch {}
  // Back in the page (from another app or the lock screen) with the preview closed: upright again.
  // (Not while a native full screen is open: the result video's must keep turning.)
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible' && !fullOpen.value && !nativeFull()) backToPortrait() })
  // A phone in a native full screen (the preview's, or the result video's in the installed app) may turn; out of it, with the preview closed, upright again.
  const fsLock = () => {
    if (!isPhone()) return
    if (nativeFull()) { try { void (screen as any).orientation?.lock?.('any')?.catch?.(() => {}) } catch {} }
    else if (!fullOpen.value) backToPortrait()
  }
  for (const e of ['fullscreenchange', 'webkitfullscreenchange']) document.addEventListener(e, fsLock)
  // An installed web app on a phone stays upright (a tablet is free to turn: the manifest has no "orientation").
  try { if (matchMedia('(display-mode: standalone)').matches) backToPortrait() } catch {}
}

/** In the full-screen preview: the phone may turn. */
export function allowRotate() {
  if (!fullOpen.value || !isPhone()) return
  try { void (screen as any).orientation?.lock?.('any')?.catch?.(() => {}) } catch {}
}
/** Out of it: upright again (a browser that can't lock ignores this; the page's own screen then shows when it is sideways). */
export function backToPortrait() {
  // (Only a phone: a tablet stays free to turn.)
  if (!isPhone()) return
  try { void (screen as any).orientation?.lock?.('portrait')?.catch?.(() => {}) } catch {}
}
