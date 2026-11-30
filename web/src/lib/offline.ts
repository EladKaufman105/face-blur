// The web app itself offline, only when the person chooses it ("Keep the app for offline" in Settings > Models, or "Download all for
// offline"): the service worker (public/sw.js) then keeps the build's files in a cache of that build, the page asks it to
// start, stop or stop keeping them, and reads its state here. Nothing is cached before that choice.
import { signal } from '@preact/signals'
import { storageKey } from './channel'
import { coep } from './isolation'

export type ShellStatus = {
  /** The worker keeps a shell in this browser (Chromium, isolated): elsewhere offline use is not offered. */
  supported: boolean
  id: string | null
  /** The person's choice is on (the worker has it too). */
  optIn: boolean
  /** The optional groups the worker keeps beside the core: 'fp16', 'people', 'speakers', 'selfie'. */
  groups: string[]
  /** This build's cache: 'complete' (every wanted file is in), 'filling', 'paused' (started and stopped part way: the page starts it again), or 'none'. */
  current: 'complete' | 'filling' | 'paused' | 'none'
  /** A complete cache of an older build exists (it answers while this build's is not complete). */
  older: boolean
  done: number
  total: number
  error: 'space' | 'network' | 'slow' | null
  /** When the error was kept (ms): a failed fill is tried again by a tap, or after a day. */
  errorAt: number
  /** The bytes of each group of this build's files. */
  sizes: Record<string, number>
  /** The bytes of each group a fill would still fetch: what is not stored yet and not an unchanged file of the last complete cache. */
  need: Record<string, number>
}

/** Offline use is offered where the page is isolated (Chromium): the worker keeps no shell in WebKit or Firefox. */
export const offlineSupported = () => 'serviceWorker' in navigator && window.isSecureContext && coep() === 'credentialless'

/** The latest state the worker gave (null: not asked yet, or no worker). */
export const shell = signal<ShellStatus | null>(null)

const KEEP = () => storageKey('offline.app')
const EXTRA = () => storageKey('offline.groups')
/** "Keep the app for offline" as the person left it. */
export const keepApp = signal<boolean>((() => { try { return localStorage.getItem(KEEP()) === '1' } catch { return false } })())
/** The optional groups the person wants kept with the core. */
export const extraGroups = signal<string[]>((() => { try { return JSON.parse(localStorage.getItem(EXTRA()) ?? '[]') } catch { return [] } })())

const IVRIT = () => storageKey('offline.ivrit')
/** Whether "Download all for offline" includes Hebrew's pack (null: the device's default: yes, except on a phone). */
export const ivritChoice = signal<boolean | null>((() => { try { const v = localStorage.getItem(IVRIT()); return v === null ? null : v === '1' } catch { return null } })())
export function rememberIvrit(on: boolean) {
  ivritChoice.value = on
  try { localStorage.setItem(IVRIT(), on ? '1' : '0') } catch {}
}

export function rememberKeep(on: boolean) {
  keepApp.value = on
  try { localStorage.setItem(KEEP(), on ? '1' : '0') } catch {}
}
export function rememberGroups(g: string[]) {
  extraGroups.value = g
  try { localStorage.setItem(EXTRA(), JSON.stringify(g)) } catch {}
}

/** The groups to keep: the person's, and RetinaFace's half-precision file when this device's graphics processor uses it (passed by the caller). */
export const wantedGroups = (fp16: boolean) => [...new Set([...extraGroups.value, ...(fp16 ? ['fp16'] : [])])]

/** A message to the active worker and its answer (null: no worker, or it did not answer). */
async function ask(msg: unknown): Promise<ShellStatus | null> {
  try {
    if (!('serviceWorker' in navigator)) return null
    const reg = await Promise.race([navigator.serviceWorker.ready, new Promise<null>((r) => setTimeout(() => r(null), 5000))])
    const sw = reg?.active
    if (!sw) return null
    return await new Promise<ShellStatus | null>((resolve) => {
      const ch = new MessageChannel()
      const t = setTimeout(() => resolve(null), 5000)
      ch.port1.onmessage = (e) => { clearTimeout(t); resolve(e.data as ShellStatus) }
      sw.postMessage(msg, [ch.port2])
    })
  } catch { return null }
}

export async function refreshShell(): Promise<ShellStatus | null> {
  const s = await ask({ type: 'status' })
  if (s) shell.value = s
  return s
}
/** Starts keeping the app (the groups beside the core); the worker goes on in the background. */
export async function startShell(groups: string[]) {
  const s = await ask({ type: 'fill', groups })
  if (s) shell.value = s
  watchShell()
}
/** Pauses the running fill (what it stored stays; Stop deletes it): the rule no longer allows it. */
export async function pauseShell() {
  const s = await ask({ type: 'pause' })
  if (s) shell.value = s
}
export async function stopShell() {
  const s = await ask({ type: 'stop' })
  if (s) shell.value = s
}
/** Stops keeping the app and deletes what was kept. */
export async function dropShell() {
  rememberKeep(false)
  const s = await ask({ type: 'off' })
  if (s) shell.value = s
}

let timer = 0
let onPause: (() => boolean) | null = null
/** What to do when a fill stopped part way (the worker was stopped, or its time was up) while the choice is on: look at the rule and start it again if it allows (true: keep watching). */
export function setPauseHandler(fn: () => boolean) { onPause = fn }
/** Reads the worker's state every second while a fill runs or is paused (and once more at its end). */
export function watchShell() {
  if (timer) return
  const tick = async () => {
    const s = await refreshShell()
    timer = 0
    const again = s && s.current === 'paused' && keepApp.value ? onPause?.() ?? false : false
    if (s && (s.current === 'filling' || again)) timer = window.setTimeout(tick, 1000)
  }
  timer = window.setTimeout(tick, 400)
}

/** Tells the worker which build this page is (index.html's meta tag, written at build time): a page of an older build gets that build's own files. */
export function announceBuild() {
  const id = document.querySelector('meta[name="onit-shell"]')?.getAttribute('content')
  if (!id || !('serviceWorker' in navigator)) return
  const post = () => navigator.serviceWorker.controller?.postMessage({ type: 'client', build: id })
  post()
  navigator.serviceWorker.addEventListener('controllerchange', post)
}
