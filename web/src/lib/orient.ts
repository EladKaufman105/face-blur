import { signal } from '@preact/signals'

// A phone is upright only (as the app is), except in the full-screen preview.
// - The manifest says "orientation": "portrait" (an installed web app stays upright on Android).
// - The full-screen preview asks the browser to let the phone turn (screen.orientation.lock('any')), and to go back to portrait on leaving.
// - Everywhere else a phone held sideways gets the "turn your phone" screen (RotateGate in ui/RotateGate.tsx), over everything: nothing unmounts.
// Plain browser tabs and iOS reject the lock calls, so every call is in try/catch.

/** The full-screen preview is open (set by the editor). */
export const fullOpen = signal(false)

/** A phone (the short side under 500 CSS px, a coarse pointer) held sideways. A tablet or a computer is never one. */
export const phoneSideways = signal(false)

const sideways = (): boolean => {
  // The device's orientation, not the page's shape: an on-screen keyboard shrinks the page's height, and an upright phone must not look sideways.
  const o = (screen as any).orientation?.type
  if (typeof o === 'string') return o.startsWith('landscape')
  const w = (window as any).orientation
  if (typeof w === 'number') return Math.abs(w) === 90
  return window.innerWidth > window.innerHeight
}

export const measure = (): boolean => {
  try {
    const short = Math.min(window.innerWidth, window.innerHeight, screen.width || 1e4, screen.height || 1e4)
    return matchMedia('(pointer: coarse)').matches && short < 500 && sideways()
  } catch { return false }
}

let started = false
export function watchOrientation() {
  if (started) return
  started = true
  const update = () => { const v = measure(); if (v !== phoneSideways.value) phoneSideways.value = v }
  update()
  addEventListener('resize', update)
  addEventListener('orientationchange', update)
  try { (screen as any).orientation?.addEventListener?.('change', update) } catch {}
}

/** In the full-screen preview: the phone may turn. */
export function allowRotate() {
  try { void (screen as any).orientation?.lock?.('any')?.catch?.(() => {}) } catch {}
}
/** Out of it: upright again (a browser that can't lock ignores this; the page's own screen then shows when it is sideways). */
export function backToPortrait() {
  try { void (screen as any).orientation?.lock?.('portrait')?.catch?.(() => {}) } catch {}
}
