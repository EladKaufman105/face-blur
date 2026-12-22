// The low-memory profile: what the web app does on an iPhone or iPad (WebKit closes a tab that uses too much memory, without a word) and on any
// device that says it has 4 GB or less. It changes how much runs at once, never what is found: one detector, no second set of detectors started
// beside the GPU's, the GPU-vs-CPU check's CPU session given back, one heavy job (faces or speech) at a time, no big speech models. A page the
// browser closed under a detection (crashmark.ts) steps down once more (level 2): a smaller fine pass, no tiles, said on the video as the
// reduced detection ("partial detection"), never silently. Pure apart from the storage and the navigator it is given (tests/lowmem.cjs).
import { storageKey } from './channel.ts'

/** 0: normal device. 1: low-memory profile. 2: the page was closed by the browser under a detection (stepped down further). */
export type LowLevel = 0 | 1 | 2

export interface Env {
  ua: string
  maxTouchPoints: number
  /** navigator.deviceMemory (Chromium only; WebKit and Firefox don't give it). */
  deviceMemory?: number
}

/** An iPhone or iPad, also an iPad whose Safari asks for the desktop site (its user agent says Macintosh; only a touch screen tells). */
export function isIOS(e: Env): boolean {
  return /iPhone|iPad|iPod/.test(e.ua) || (/Macintosh/.test(e.ua) && e.maxTouchPoints > 1)
}

/** Whether the profile applies: iOS / iPadOS, or a device that reports 4 GB or less. */
export function lowMemoryEnv(e: Env): boolean {
  return isIOS(e) || (e.deviceMemory !== undefined && e.deviceMemory <= 4)
}

/** The page's own environment (tests can pin it with ?lowmem=0|1|2 on localhost). */
function env(): Env {
  if (typeof navigator === 'undefined') return { ua: '', maxTouchPoints: 0 }
  const n = navigator as any
  return { ua: n.userAgent ?? '', maxTouchPoints: n.maxTouchPoints ?? 0, deviceMemory: typeof n.deviceMemory === 'number' ? n.deviceMemory : undefined }
}

/** This device is a low-memory one (iPhone, iPad, 4 GB or less), whatever the level: what only such devices do (breadcrumbs, the orphan check) never touches the others. */
export const lowMemoryDevice = (): boolean => lowMemoryEnv(env())

const KILLED = 'lowmem.killed'
const store = (): Storage | null => { try { return typeof localStorage === 'undefined' ? null : localStorage } catch { return null } }

/** How many times in a row the browser closed the page under a detection on this device (0 after a detection that ended well). */
export function killedCount(s: Pick<Storage, 'getItem'> | null = store()): number {
  try {
    const n = Number(s?.getItem(storageKey(KILLED)))
    return Number.isFinite(n) && n > 0 ? Math.min(9, Math.floor(n)) : 0
  } catch { return 0 }
}

/** The browser closed the page under a detection (crashmark.ts found its note): the next runs on this device use the lighter level. */
export function noteKilled(s: Pick<Storage, 'getItem' | 'setItem'> | null = store(), ios: boolean = isIOS(env())): void {
  // An iPhone or iPad is trusted again only after IOS_GOOD_RUNS detections that ended well (one good run at the lighter level proved little: the next run, back at the normal one, was closed again).
  try { s?.setItem(storageKey(KILLED), String(Math.min(9, Math.max(killedCount(s) + 1, ios ? IOS_GOOD_RUNS : 1)))) } catch {}
}
/** Detections that must end well after a kill, on an iPhone or iPad, before the normal profile comes back. */
export const IOS_GOOD_RUNS = 3

/** A detection ended well: the device is trusted with the normal profile again. */
export function noteDetectionOk(s: Pick<Storage, 'removeItem' | 'getItem'> & Partial<Pick<Storage, 'setItem'>> | null = store(), ios: boolean = isIOS(env())): void {
  try {
    const n = killedCount(s)
    if (n <= 0) return
    // On an iPhone or iPad each good run takes one off; elsewhere one good run forgets the kill.
    if (ios && n > 1 && s?.setItem) s.setItem(storageKey(KILLED), String(n - 1))
    else s?.removeItem(storageKey(KILLED))
  } catch {}
}

/** The level for [e] (pure): 0 normal; 1 the profile; 2 the profile after a kill. A device that is not low-memory but was killed also steps down. */
export function levelOf(e: Env, killed: number): LowLevel {
  if (killed > 0) return 2
  return lowMemoryEnv(e) ? 1 : 0
}

/** For tests on localhost only: ?lowmem=0|1|2 pins the level. */
function pinned(): LowLevel | null {
  try {
    if (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') return null
    const v = new URLSearchParams(location.search).get('lowmem')
    return v === '0' ? 0 : v === '1' ? 1 : v === '2' ? 2 : null
  } catch { return null }
}

/** An iPhone or iPad right now (speech: the big models are never run there). Not the 4 GB rule: an Android phone keeps its Hebrew model. */
export const iosDevice = (): boolean => isIOS(env())

/**
 * The backend face detection runs on: an iPhone or iPad never uses WebGPU for it (Safari closes the tab, without a word, and the GPU's buffers can't be measured there):
 * the plain WebAssembly path, one thread, the same frame size and rate as any CPU (960 px; nothing is lowered, so nothing is marked partial). A page address with
 * ?backend=wasm|webgpu still decides (to compare on a device). Pure (tests/lowmemlogic.cjs).
 */
export function detectBackendOf(e: Env, search: string): 'wasm' | 'webgpu' | undefined {
  const b = new URLSearchParams(search).get('backend')
  if (b === 'wasm' || b === 'webgpu') return b
  return isIOS(e) ? 'wasm' : undefined
}
export const detectBackend = (): 'wasm' | 'webgpu' | undefined => detectBackendOf(env(), location.search)

/** The level on this device now. */
export function lowLevel(): LowLevel {
  return pinned() ?? levelOf(env(), killedCount())
}

/** The profile applies (level 1 or 2). */
export const lowMemory = (): boolean => lowLevel() > 0

/** What a level means for a detection (the analysis worker reads it from the request: it has no storage). */
export interface DetectProfile {
  /** CPU detectors side by side. */
  workers: number
  /** The GPU is never left for a second set of detectors started beside it (the spare pool). */
  noSpare: boolean
  /** The GPU-vs-CPU check gives its CPU session back once it ends. */
  freeCheck: boolean
  /** The fine pass's longest side is capped here (px; 0: not capped); a cap makes the detection reduced (said on the video). */
  capSide: number
  /** Extended's tiles (and their second decode) are off: the detection is reduced (said on the video). */
  noTiles: boolean
}

export function profileOf(level: LowLevel): DetectProfile | null {
  if (level === 0) return null
  return { workers: 1, noSpare: true, freeCheck: true, capSide: level === 2 ? 640 : 0, noTiles: level === 2 }
}

// ------------------------------------------------------------------ one heavy job at a time

/**
 * Faces and speech are each a runtime with its own heap of hundreds of MB: on a low-memory device they take turns. [heavy] waits until
 * the other one is done (not at all on another device), and returns the release. A cancel ([signal]) leaves the line.
 */
/** What a speech job ends before it starts (templaterun.ts registers the prepared detector's end here: this file imports nothing of the workers' jobs). */
const speechStarts: (() => void)[] = []
export const onSpeechStart = (fn: () => void) => { speechStarts.push(fn) }
export const speechStarting = () => speechStarts.forEach((f) => f())

let heavyTail: Promise<void> = Promise.resolve()
let heavyBusy = 0
export function heavyJobs(): number { return heavyBusy }

// ------------------------------------------------------------------ background work that gives way to a heavy job

/**
 * The filmstrip (a second decoder of the whole video) and the detector prepared ahead (the models and the runtime, hundreds of MB) are not jobs the person asked for,
 * and on a low-memory device they must never run beside a face detection or a speech recognition (an iPhone's tab is closed when they pile up), nor beside each other.
 * [bgBegin]/[bgEnd] name what runs; [onQuiet] hears every change (a job started or ended, a background job begun or ended).
 */
const bg = new Set<string>()
const quietListeners = new Set<() => void>()
const ping = () => { quietListeners.forEach((f) => { try { f() } catch { /* a listener's failure is its own */ } }) }
export const onQuiet = (f: () => void) => { quietListeners.add(f); return () => { quietListeners.delete(f) } }
export const bgBegin = (name: string) => { if (!bg.has(name)) { bg.add(name); ping() } }
export const bgEnd = (name: string) => { if (bg.delete(name)) ping() }
export const bgRunning = (name: string) => bg.has(name)
export async function heavy(signal?: AbortSignal, on = lowMemory(), onWait?: (waiting: boolean, cancel: () => void) => void): Promise<() => void> {
  if (!on) return () => {}
  // The wait can be ended by its own Cancel too (the strip's), as well as by [signal].
  const own = new AbortController()
  const outer = signal
  const fromOuter = () => own.abort()
  outer?.addEventListener('abort', fromOuter, { once: true })
  if (outer?.aborted) own.abort()
  signal = own.signal
  // [onWait] hears of a job that has to wait for the other one (so the strip can say so instead of sitting at 0%), and when it stops waiting.
  const waits = heavyBusy > 0
  if (waits) onWait?.(true, () => own.abort())
  const before = heavyTail
  let release!: () => void
  heavyTail = new Promise<void>((r) => { release = r })
  let gone = false
  const free = () => { if (!gone) { gone = true; heavyBusy--; release(); ping() } }
  heavyBusy++
  ping()
  try {
    await new Promise<void>((ok, no) => {
      before.then(ok)
      signal?.addEventListener('abort', () => no(new Error('aborted')), { once: true })
      if (signal?.aborted) no(new Error('aborted'))
    })
  } catch (e) {
    // Out of the line, but the ones behind still wait for the ones before it.
    if (!gone) { gone = true; heavyBusy--; before.then(release); ping() }
    throw e
  } finally {
    outer?.removeEventListener('abort', fromOuter)
    if (waits) onWait?.(false, () => {})
  }
  return free
}

