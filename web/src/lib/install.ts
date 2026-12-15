// The offer to add ONIT to the home screen (a web-only thing: the Android app is installed from the release).
// Shown once in a while to a person in a phone's or tablet's browser tab: Chromium browsers hand over their own install
// prompt (beforeinstallprompt, kept here from the page's start), Safari on iPhone and iPad has none (so the steps are shown),
// and other browsers get the steps of their menu. Never in the installed app, on a computer or in an app's built-in browser.
import { storageKey } from './channel'
import { installed } from './share'

export type InstallMode = 'native' | 'ios' | 'manual'

const SNOOZE_KEY = storageKey('install-snooze')
const DONE_KEY = storageKey('install-done')
const SNOOZE_MS = 14 * 24 * 3600 * 1000
/** The wait after the page opens, and the longest wait for a Chromium browser's own prompt. */
export const SHOW_AFTER_MS = 1500
export const EVENT_WAIT_MS = 4000

interface InstallEvent extends Event {
  prompt(): Promise<void>
  userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }>
}

let deferred: InstallEvent | null = null
const waiting = new Set<() => void>()

/** Called from main.tsx before the first render: the browser's prompt is kept (and its own mini-bar kept away) for the sheet. */
export function captureInstall(): void {
  addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault()
    deferred = e as InstallEvent
    waiting.forEach((f) => f())
  })
  addEventListener('appinstalled', () => { deferred = null; markDone() })
}

function read(key: string): string | null { try { return localStorage.getItem(key) } catch { return null } }
function write(key: string, v: string) { try { localStorage.setItem(key, v) } catch {} }

export function markDone(): void { write(DONE_KEY, '1') }
export function snooze(): void { write(SNOOZE_KEY, String(Date.now())) }
function snoozed(): boolean {
  const at = Number(read(SNOOZE_KEY))
  return Number.isFinite(at) && at > 0 && Date.now() - at < SNOOZE_MS
}

const ua = () => navigator.userAgent
/** An app's built-in browser (Instagram, Facebook, TikTok, WhatsApp, Android's WebView...), where nothing can be installed. */
export const inAppBrowser = (): boolean => /FBAN|FBAV|FB_IAB|Instagram|TikTok|musical_ly|Bytedance|WhatsApp|Snapchat|Line\/|Twitter|MicroMessenger|Telegram|; wv\)/i.test(ua())
const iOS = (): boolean => /iPhone|iPad|iPod/.test(ua()) || (/Macintosh/.test(ua()) && navigator.maxTouchPoints > 1)
const iosSafari = (): boolean => iOS() && /Safari\//.test(ua()) && !/CriOS|FxiOS|EdgiOS|OPiOS|OPT\/|GSA\/|DuckDuckGo|Brave/.test(ua())
const chromium = (): boolean => !iOS() && /Chrome\/|SamsungBrowser|Edg\/|OPR\//.test(ua()) && !/Firefox\//.test(ua())
const touchDevice = (): boolean => { try { return matchMedia('(pointer: coarse)').matches } catch { return false } }

/** Which offer fits this browser right now, or null for none. (The prompt of a Chromium browser may still be on its way.) */
export function installMode(): InstallMode | null {
  try {
    if (installed() || inAppBrowser() || !touchDevice() || read(DONE_KEY) === '1' || snoozed()) return null
    if (deferred) return 'native'
    if (iOS()) return iosSafari() ? 'ios' : null
    return chromium() ? null : 'manual'
  } catch { return null }
}

/** Whether a Chromium browser might still deliver its prompt (so the offer waits for it, up to EVENT_WAIT_MS). */
const mayGetEvent = (): boolean => !deferred && !iOS() && chromium()

/** The home screen with nothing over it: no sheet, dialog or "turn your phone" screen, and no video, analysis or export going on. */
export function onStartScreen(): boolean {
  return !!document.querySelector('.home-grid') && !document.querySelector('.sheet-back, [role=dialog], [role=alertdialog], .rotate-gate, .analyze')
}

/** Asks the browser's own prompt; true when the person accepted. */
export async function promptInstall(): Promise<boolean> {
  const e = deferred
  if (!e) return false
  deferred = null
  try {
    await e.prompt()
    const { outcome } = await e.userChoice
    if (outcome === 'accepted') { markDone(); return true }
  } catch {}
  return false
}

/** Once per page: after SHOW_AFTER_MS, on the start screen, calls show(mode) when an offer fits. */
export function scheduleInstallOffer(show: (mode: InstallMode) => void): void {
  const t0 = performance.now()
  let fired = false
  const attempt = () => {
    if (fired) return
    const mode = installMode()
    if (!mode) return
    fired = true
    if (onStartScreen()) show(mode)
  }
  setTimeout(() => {
    if (fired) return
    if (installMode()) return attempt()
    if (!mayGetEvent()) return
    // A Chromium browser that has not sent its prompt yet: wait for it, but give up at EVENT_WAIT_MS (it is usually installed already or not eligible).
    const on = () => { waiting.delete(on); clearTimeout(giveUp); attempt() }
    const giveUp = setTimeout(() => waiting.delete(on), Math.max(0, EVENT_WAIT_MS - (performance.now() - t0)))
    waiting.add(on)
  }, SHOW_AFTER_MS)
}
