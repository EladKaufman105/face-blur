// Downloading the speech models from Settings > Models, as the Android app's ModelDownloads does: one pack at a time in
// the order asked, each started only when the person's network rule allows it, Cancel, Retry, "Download now" for one that
// waits for Wi-Fi, the question before mobile data, the licence consent for a pack whose terms need accepting, and the
// states the sheet shows (queued, downloading N%, checking, waiting, failed).
//
// A download is NOT a downloader of ours: it loads the model with the very pipeline a subtitles job opens (workers/subs.worker.ts,
// `preload`), so Transformers.js fetches, and puts into Cache Storage "transformers-cache" under its own keys, exactly the files a
// later run reads, with no network. The pipeline is released as soon as the files are there. Cancel ends that worker (the files
// already complete stay in the cache and are not fetched again by the next try).
import { batch, effect, signal } from '@preact/signals'
import { storageKey } from './channel'
import { t } from '../i18n'
import { gateShown } from './orient'
import { busyRepos, device, ivritOnDevice, markBusy, MODELS, modelsVersion, packPlan, PACK_MODELS, planCached, preloading, type ModelKey } from './speech'
import { dropShell, keepApp, offlineSupported, pauseShell, rememberKeep, setPauseHandler, shell, startShell, stopShell, wantedGroups } from './offline'
import type { PreloadRequest, SubsMessage } from '../workers/subs.worker'

// ------------------------------------------------------------------ the network rule (the app's NetworkRule / NetworkPolicy)

export { decide, DEFAULT_RULE, RULE_CHOICES_MB, sizeKnown } from './netrule'
export type { Decision, Net, Rule } from './netrule'
import { decide, DEFAULT_RULE, RULE_CHOICES_MB, type Decision, type Net, type Rule } from './netrule'

function netNow(): Net {
  if (typeof navigator === 'undefined' || navigator.onLine === false) return 'none'
  const c = (navigator as any).connection
  return c && (c.type === 'cellular' || c.saveData === true) ? 'metered' : 'unmetered'
}
/** Whether this browser can tell mobile data from Wi-Fi (Chrome on Android): where it can't, every connection counts as Wi-Fi. */
export const canTellMetered = () => typeof navigator !== 'undefined' && !!(navigator as any).connection && 'type' in (navigator as any).connection
export const net = signal<Net>(netNow())
export const online = signal<boolean>(typeof navigator === 'undefined' || navigator.onLine !== false)

const RULE_KEY = () => storageKey('models.rule')
function readRule(): Rule {
  try {
    const r = JSON.parse(localStorage.getItem(RULE_KEY()) ?? 'null')
    if (r && typeof r.wifiOnly === 'boolean' && RULE_CHOICES_MB.includes(r.askOverMb)) return { wifiOnly: r.wifiOnly, askOverMb: r.askOverMb }
  } catch {}
  return DEFAULT_RULE
}
export const rule = signal<Rule>(readRule())
/** The person changed the rule: waiting downloads are looked at again. */
export function updateRule(r: Rule) {
  rule.value = r
  try { localStorage.setItem(RULE_KEY(), JSON.stringify(r)) } catch {}
  pump()
  pumpShell()
}

// ------------------------------------------------------------------ the packs

export type Fail = 'space' | 'network' | 'server' | 'memory'
export type Job =
  | { kind: 'queued' }
  | { kind: 'downloading'; loaded: number; total: number }
  /** All the files are here and the model is being opened to check it (no percent exists for this). */
  | { kind: 'checking' }
  | { kind: 'waiting'; wifi: boolean }
  | { kind: 'failed'; reason: Fail }

/** Each pack's job, while it has one (a finished or cancelled pack has none). */
export const jobs = signal<Partial<Record<ModelKey, Job>>>({})
/** The packs whose files are all in the browser. */
export const readyPacks = signal<ModelKey[]>([])
// The Hebrew model being on the device makes it the default for Hebrew (lib/speech.ts defaultQuality).
effect(() => { ivritOnDevice.value = readyPacks.value.includes('ivrit') })

const setJob = (k: ModelKey, j: Job | null) => {
  const next = { ...jobs.value }
  if (j) next[k] = j; else delete next[k]
  jobs.value = next
  titleProgress()
}

/** Which packs are in the browser (read again after a download, a delete, or a model changing elsewhere). */
export async function refreshReady() {
  const have: ModelKey[] = []
  for (const k of PACK_MODELS) if (await planCached(packPlan(k))) have.push(k)
  readyPacks.value = have
  return have
}
const isReady = (k: ModelKey) => readyPacks.value.includes(k)
/** What a pack still has to download: all of it (a file that is complete in the cache is not fetched again, but a partial one isn't kept). */
const bytesLeft = (k: ModelKey) => (isReady(k) ? 0 : packPlan(k).bytes)

/** Licence terms to accept before a pack downloads (the app's `requiresAcceptance`, kept per pack and licence version). None of the web's speech packs needs it (MIT, Apache-2.0: the app's registry says the same). */
export const PACK_TERMS: Record<ModelKey, { requiresAcceptance: boolean; version: number; licence: string }> = {
  ivrit: { requiresAcceptance: false, version: 1, licence: 'Apache-2.0' },
  base: { requiresAcceptance: false, version: 1, licence: 'MIT' },
  small: { requiresAcceptance: false, version: 1, licence: 'MIT' },
  large: { requiresAcceptance: false, version: 1, licence: 'MIT' },
}
const ACCEPT_KEY = () => storageKey('models.accepted')
const accepted = (): Record<string, number> => { try { return JSON.parse(localStorage.getItem(ACCEPT_KEY()) ?? '{}') } catch { return {} } }
/** A pack deleted: its acceptance of the licence terms goes (a later download asks again), as the app's ModelStore.delete. */
export function forgetAcceptance(repo: string) {
  const all = accepted()
  for (const k of PACK_MODELS) if (MODELS[k].repo === repo) delete all[k]
  try { localStorage.setItem(ACCEPT_KEY(), JSON.stringify(all)) } catch {}
}
const consentNeeded = (keys: ModelKey[]) => keys.filter((k) => PACK_TERMS[k].requiresAcceptance && accepted()[k] !== PACK_TERMS[k].version)

// ------------------------------------------------------------------ what the sheet asks the person

/** "Download on mobile data?": the packs a tap asked for and their size. */
/** [shell]: keeping the app for offline is part of the tap (its bytes are in [bytes]). */
export const question = signal<{ keys: ModelKey[]; bytes: number; shell: boolean } | null>(null)
/** The licence consent before a download: the packs whose terms are not accepted, and what the tap asked for. */
export const consentAsk = signal<{ need: ModelKey[]; want: ModelKey[]; shell?: boolean } | null>(null)
/** A line shown over the app for a few seconds (the app's toast): a model ready, a download failed. */
export const toast = signal<{ id: number; text: string } | null>(null)
let toastId = 0
let toastTimer = 0
/** The toast leaves after a few seconds, counted from when it can be seen: not while the "turn your phone" screen covers it. */
const armToast = () => {
  clearTimeout(toastTimer)
  toastTimer = window.setTimeout(() => { toastTimer = 0; if (!gateShown.peek()) toast.value = null }, 5000)
}
function say(text: string) {
  toast.value = { id: ++toastId, text }
  armToast()
}
// A test's hook (localhost only): shows a toast.
try { if (location.hostname === 'localhost') (window as any).__sayToast = say } catch {}
// The screen goes: a toast that waited under it gets its few seconds now.
gateShown.subscribe((on) => { if (!on && toast.peek() && toastTimer === 0) armToast() })
export const dismissToast = () => { toast.value = null }

/** A pack's name as the sheet and the toasts write it. */
export const packLabel = (k: ModelKey) => (k === 'ivrit' ? t('כתוביות בעברית') : MODELS[k].label)

// ------------------------------------------------------------------ the queue

const queue: ModelKey[] = []
const mobileOk = new Set<ModelKey>()
const wifiWait = new Set<ModelKey>()
let active: { key: ModelKey; dead: boolean; stop: (why: 'cancel' | 'pause') => void } | null = null

/** True while something is queued, waiting or downloading. */
export const pending = () => queue.length > 0

/**
 * A tap on a download button: queues [keys] (the ones that can be downloaded), or asks first (`question`) when they are too big
 * for mobile data by the person's rule. Nothing starts before the answer.
 * @returns what happens now ('wait-net': the sheet says it starts when online).
 */
export function request(keys: ModelKey[], opts: { shell?: boolean } = {}): Decision {
  const want = [...new Set(keys)].filter((k) => !isReady(k) && (!jobs.value[k] || jobs.value[k]!.kind === 'failed'))
  const sb = opts.shell && offlineSupported() ? shellNeedBytes() : 0
  const wantShell = sb > 0
  if (!want.length && !wantShell) return 'start'
  void keepStorage()
  // Terms that need accepting come first, for every pack of the tap in one question; nothing is queued before that.
  const need = consentNeeded(want)
  if (need.length) {
    consentAsk.value = { need, want, shell: opts.shell }
    return 'start'
  }
  const bytes = want.reduce((n, k) => n + bytesLeft(k), 0) + sb
  // Keeping the app is never started with Save-Data on unless the person says yes.
  const d = wantShell && saveData() && net.value !== 'none' ? 'ask' : decide(rule.value, net.value, bytes, { asking: true })
  if (d === 'ask') {
    question.value = { keys: want, bytes, shell: wantShell }
    return d
  }
  enqueue(want, false, false)
  if (wantShell) shellStart(d)
  return d
}

/** "Accept & download": the terms are recorded and the tap goes on as it was (the network rule still applies). */
export function acceptConsent(): Decision {
  const a = consentAsk.value
  if (!a) return 'start'
  // One step: a watcher (the Hebrew offer) never sees the consent gone and no job or question yet.
  return batch(() => {
    consentAsk.value = null
    const all = accepted()
    for (const k of a.need) all[k] = PACK_TERMS[k].version
    try { localStorage.setItem(ACCEPT_KEY(), JSON.stringify(all)) } catch {}
    return request(a.want, { shell: a.shell })
  })
}
/** The consent was cancelled: nothing is queued and nothing is recorded. */
export const declineConsent = () => { consentAsk.value = null }

/** The answer to the question: download now on mobile data, or wait for Wi-Fi (every pack it asked about waits, small ones too). */
export function answer(downloadNow: boolean) {
  const q = question.value
  if (!q) return
  // One step: a watcher of the question and the jobs (the Hebrew offer) never sees the question gone and no job yet.
  batch(() => {
    question.value = null
    enqueue(q.keys, !downloadNow, downloadNow)
  })
  if (q.shell) {
    if (downloadNow) { shellMobileOk = true; shellStart('start') } else { shellWifiWait = true; shellWaiting.value = { wifi: true } }
  }
}
export const dismissQuestion = () => { if (question.value?.shell) markLater(); question.value = null }

/** "Download now" on a download that waits for Wi-Fi. */
export function downloadNow(k: ModelKey) {
  mobileOk.add(k)
  wifiWait.delete(k)
  pump()
}

function enqueue(keys: ModelKey[], waitForWifi: boolean, mobile: boolean) {
  for (const k of keys) {
    if (!queue.includes(k)) queue.push(k)
    if (mobile) { mobileOk.add(k); wifiWait.delete(k) } else if (waitForWifi) { wifiWait.add(k); mobileOk.delete(k) }
    if (active?.key !== k) setJob(k, { kind: 'queued' })
  }
  pump()
}

/** Stops a download (the files already complete stay, to continue later) or takes it off the queue. */
export function cancel(k: ModelKey) {
  const i = queue.indexOf(k)
  if (i >= 0) queue.splice(i, 1)
  mobileOk.delete(k)
  wifiWait.delete(k)
  if (active?.key === k) active.stop('cancel')
  setJob(k, null)
  pump()
}

/** Looks at the queue again: marks what waits, pauses what may not go on, starts the next. */
function pump() {
  for (const k of [...queue]) if (isReady(k) && active?.key !== k) { queue.splice(queue.indexOf(k), 1); setJob(k, null) }
  const d = (k: ModelKey) => decide(rule.value, net.value, bytesLeft(k), { mobileOk: mobileOk.has(k), wifiWait: wifiWait.has(k) })
  for (const k of queue) {
    if (k === active?.key && !active.dead) continue
    const x = d(k)
    setJob(k, x === 'start' ? { kind: 'queued' } : { kind: 'waiting', wifi: x !== 'wait-net' })
  }
  if (active && !active.dead) {
    const x = d(active.key)
    if (x !== 'start') {
      // The network changed under it: it waits (its complete files kept) and goes on by itself.
      const k = active.key
      active.stop('pause')
      setJob(k, { kind: 'waiting', wifi: x !== 'wait-net' })
    }
  }
  if (!active) {
    const next = queue.find((k) => d(k) === 'start')
    if (next) begin(next)
  }
}

function begin(k: ModelKey) {
  let stopped: 'cancel' | 'pause' | null = null
  let stopNow = () => {}
  const me = { key: k, dead: false, stop: (why: 'cancel' | 'pause') => { stopped = why; me.dead = true; stopNow() } }
  active = me
  setJob(k, { kind: 'downloading', loaded: 0, total: packPlan(k).bytes })
  const aborted = new Promise<'stopped'>((r) => { stopNow = () => r('stopped') })
  download(k, (j) => { if (!stopped) setJob(k, j) }, aborted).then(async () => {
    // Ready only when its files really are all in the browser.
    if (!(await planCached(packPlan(k)))) throw new DownloadError('the model\'s files are not all in the browser', 'network')
  }).then(
    () => {
      const q = queue.indexOf(k)
      if (q >= 0) queue.splice(q, 1)
      mobileOk.delete(k); wifiWait.delete(k)
      // Ready before the job goes: a watcher of the two (the Hebrew offer) never sees the job end with the model not there.
      readyPacks.value = [...new Set([...readyPacks.value, k])]
      setJob(k, null)
      modelsVersion.value++
      say(t('המודל מוכן: %s', packLabel(k)))
    },
    (e) => {
      if (e instanceof Stopped || stopped) {
        // Paused by the network: it stays queued (pump marks it); cancelled by the person: off the queue already.
        return
      }
      const q = queue.indexOf(k)
      if (q >= 0) queue.splice(q, 1)
      mobileOk.delete(k); wifiWait.delete(k)
      const reason = (e as DownloadError).reason ?? 'network'
      console.warn(`ONIT models: ${k} not downloaded: ${(e as Error)?.message ?? e}`)
      setJob(k, { kind: 'failed', reason })
      say(t('הורדת המודל נכשלה: %s', packLabel(k)))
    },
  ).finally(() => {
    if (active === me) active = null
    void refreshReady().then(() => pump())
  })
}

class Stopped extends Error {}
class DownloadError extends Error {
  constructor(message: string, readonly reason: Fail) { super(message) }
}

/** Kept free beyond the files themselves (the app's SPACE_MARGIN). */
const SPACE_MARGIN = 50e6

function reasonOf(code: string, message: string): Fail {
  if (code === 'memory') return 'memory'
  if (/quota|no space|not enough space|storage/i.test(message)) return 'space'
  if (/could not locate file|unauthorized|forbidden|\b(40\d|50\d)\b/i.test(message)) return 'server'
  return 'network'
}

/** Loads [k]'s model in a worker (downloading what it needs into the cache) and releases it. Rejects with a DownloadError. */
async function download(k: ModelKey, report: (j: Job) => void, aborted: Promise<'stopped'>): Promise<void> {
  const plan = packPlan(k)
  // Room first (the app checks free space before each file).
  try {
    const e = await navigator.storage?.estimate?.()
    if (e?.quota && e.quota - (e.usage ?? 0) < plan.bytes + SPACE_MARGIN) throw new DownloadError('not enough space', 'space')
  } catch (err) { if (err instanceof DownloadError) throw err }
  // A subtitles job in this tab is using the model (its files are coming in or in use): wait for it, never fetch the same files twice.
  let gone = false
  void aborted.then(() => { gone = true })
  while (busyRepos.value.includes(plan.repo) && !gone) {
    report({ kind: 'queued' })
    await new Promise((r) => setTimeout(r, 700))
  }
  if (gone) throw new Stopped()
  preloading.add(plan.repo)
  await new Promise<void>((resolve, reject) => {
    const w = new Worker(new URL('../workers/subs.worker.ts', import.meta.url), { type: 'module' })
    // Held like a job in use: Settings > Models won't delete the model (in any tab) while its files come in.
    markBusy(plan.repo, true)
    let over = false
    const end = (fn: () => void) => {
      if (over) return
      over = true
      preloading.delete(plan.repo)
      markBusy(plan.repo, false)
      w.onmessage = null; w.onerror = null
      w.terminate()
      fn()
    }
    void aborted.then(() => end(() => reject(new Stopped())))
    w.onmessage = (e: MessageEvent<SubsMessage>) => {
      const m = e.data
      switch (m.type) {
        case 'download': return report(m.total > 0 && m.loaded >= m.total ? { kind: 'checking' } : { kind: 'downloading', loaded: m.loaded, total: m.total })
        case 'load': return report({ kind: 'checking' })
        case 'preloaded': return end(resolve)
        case 'error': {
          const reason = reasonOf(m.code, m.message)
          // Not a failure of the download (out of memory, or a file that would not open as a model, while it opens): the files may be
          // whole, which is what was asked for. A file still being stored when another fails is waited for, a few seconds at most.
          if (reason === 'memory' || (reason === 'network' && !/fetch|network|load failed|offline/i.test(m.message))) {
            const t0 = Date.now()
            const look = () => planCached(plan).then((have) => {
              if (have) end(resolve)
              else if (Date.now() - t0 < 4000) setTimeout(look, 300)
              else end(() => reject(new DownloadError(m.message, reason)))
            })
            void look()
          } else end(() => reject(new DownloadError(m.message, reason)))
          return
        }
      }
    }
    w.onerror = (e) => end(() => reject(new DownloadError(e.message || 'error', reasonOf('failed', e.message || ''))))
    // The CPU path and one thread: the same files as a job's for this plan (the file kinds are in the request), without starting a graphics processor for a download.
    const req: PreloadRequest = { preload: true, repo: plan.repo, revision: plan.revision, device: 'wasm', encDtype: plan.encDtype, dtype: plan.dtype, threads: 1 }
    w.postMessage(req)
  })
}

// ------------------------------------------------------------------ keeping the app for offline (the service worker's shell cache)

/** Keeping the app waits for Wi-Fi (or for a network). */
export const shellWaiting = signal<{ wifi: boolean } | null>(null)
let shellMobileOk = false
let shellWifiWait = false
const saveData = () => (navigator as any).connection?.saveData === true
/** The groups kept beside the core: the person's, and RetinaFace's half-precision file when this device's graphics processor uses it. */
export const groupsNow = () => wantedGroups(device.value.gpu?.f16 === true)

/** The bytes keeping the app still takes now: only the files that have to be fetched (not stored yet, not an unchanged file of the last complete cache); 0 when this browser can't keep it. */
export function shellNeedBytes(): number {
  const s = shell.value
  // Not known yet: unknown is not "nothing to fetch" (the rule then asks or waits on mobile data instead of starting).
  if (!s) return Number.POSITIVE_INFINITY
  if (!s.supported) return 0
  return ['core', ...groupsNow()].reduce((n, g) => n + (s.need?.[g] ?? 0), 0)
}

function shellDecision(asking = false): Decision {
  // Nothing left to fetch (all of it stored or copied): finishing needs no network, whatever the rule says.
  if (shellNeedBytes() === 0) return 'start'
  if (saveData() && net.value !== 'none' && !shellMobileOk) return 'ask'
  return decide(rule.value, net.value, shellNeedBytes(), { mobileOk: shellMobileOk, wifiWait: shellWifiWait, asking })
}

async function fillShell() {
  shellWaiting.value = null
  rememberKeep(true)
  await startShell(groupsNow())
}

function shellStart(d: Decision) {
  if (d === 'start') void fillShell()
  else shellWaiting.value = { wifi: d !== 'wait-net' }
}

/**
 * The network or the rule changed: a fill that waits starts when the rule allows it; a fill that runs and is no longer allowed (the
 * connection went to mobile data under "Wi-Fi only", or the network is gone) is paused, its files kept, and waits the same way.
 */
function pumpShell() {
  const running = shell.value?.current === 'filling'
  if (!shellWaiting.value && !running) return
  const d = shellDecision()
  if (d === 'start') {
    if (shellWaiting.value) void fillShell()
    return
  }
  if (running) void pauseShell()
  shellWaiting.value = { wifi: d !== 'wait-net' }
}

/** "Download now" on keeping the app, which waits for Wi-Fi. */
export function shellDownloadNow() {
  shellMobileOk = true
  shellWifiWait = false
  pumpShell()
}

/** The switch "Keep the app for offline": on (by the network rule, as the models'), or off (what was kept is deleted). */
export function setKeepApp(on: boolean) {
  if (on) { rememberKeep(true); request([], { shell: true }) } else {
    shellWaiting.value = null
    shellMobileOk = shellWifiWait = false
    void dropShell()
  }
}

/** "Try again" after a failed fill: by the rule, as a first start. */
export function retryShell() { request([], { shell: true }) }

/** Cancel while the app is being kept or waits to be. */
export function cancelShell() {
  shellWaiting.value = null
  shellMobileOk = shellWifiWait = false
  rememberKeep(false)
  void stopShell()
}

/** A new version's files to keep, over mobile data: a note in the Models sheet (never a question over the editor). */
export const shellOffer = signal<{ bytes: number } | null>(null)
const LATER = () => storageKey('offline.later')
/** The person said "Later" (or dismissed the question): not offered again this session, nor for 24 hours. */
function laterActive() {
  try {
    if (sessionStorage.getItem(LATER()) === '1') return true
    return Date.now() - Number(localStorage.getItem(LATER()) ?? 0) < 24 * 3600 * 1000
  } catch { return false }
}
function markLater() {
  try { sessionStorage.setItem(LATER(), '1'); localStorage.setItem(LATER(), String(Date.now())) } catch {}
}
export function shellOfferNow() { shellOffer.value = null; shellMobileOk = true; void fillShell() }
export function shellOfferWifi() { shellOffer.value = null; shellWifiWait = true; shellWaiting.value = { wifi: true } }
export function shellOfferLater() { shellOffer.value = null; markLater() }

/**
 * The page loaded (or a newer worker took over) with the choice on, or a fill is found paused. What is still to fetch is kept by the rule, as
 * for a first start: started (Wi-Fi, or small), waiting, or, over mobile data, offered in the Models sheet (never asked over the editor).
 * A fill that failed is not tried again by itself for a day.
 */
export function resumeShell(s: NonNullable<typeof shell.value>): boolean {
  if (!s.supported || shellWaiting.value || s.current === 'filling') return false
  if (s.current === 'complete' && shellNeedBytes() === 0) return false
  if (s.error && Date.now() - s.errorAt < 24 * 3600 * 1000) return false
  const bytes = shellNeedBytes()
  const d = shellDecision(true)
  if (d === 'start') void fillShell()
  else if (d === 'ask') { if (!laterActive()) shellOffer.value = { bytes } } else shellStart(d)
  return d === 'start'
}
setPauseHandler(() => {
  const s = shell.value
  if (!keepApp.value || !s) return false
  resumeShell(s)
  // (Watched while it goes on; when it waits, the network's or the rule's change starts it.)
  return !shellWaiting.value && !shellOffer.value
})

// ------------------------------------------------------------------ the network, storage, the tab's title

function changed() {
  online.value = navigator.onLine !== false
  const n = netNow()
  if (n === net.value) return
  net.value = n
  pump()
  pumpShell()
}
if (typeof window !== 'undefined') {
  addEventListener('online', changed)
  addEventListener('offline', changed)
  ;(navigator as any).connection?.addEventListener?.('change', changed)
}

/** True when the browser promised to keep this site's data (the models) when space gets low; null: not asked / can't say. */
export const persisted = signal<boolean | null>(null)

/** Asks the browser not to evict the site's storage (the downloaded models): called when the person downloads for offline use. */
export async function keepStorage(): Promise<boolean | null> {
  try {
    if (!navigator.storage?.persist) return null
    const have = (await navigator.storage.persisted?.()) ?? false
    persisted.value = have || (await navigator.storage.persist())
  } catch {
    persisted.value = null
  }
  return persisted.value
}
export async function readPersisted() {
  // Only a yes is shown before the person has downloaded anything: "may be cleared" is what a download for offline reports.
  try { if (await navigator.storage?.persisted?.()) persisted.value = true } catch {}
}

let baseTitle: string | null = null
/** The notification's web kin: the tab's title carries the download's percent while one runs ("(37%) ONIT"). */
function titleProgress() {
  if (typeof document === 'undefined') return
  const d = Object.values(jobs.value).find((j) => j?.kind === 'downloading') as Extract<Job, { kind: 'downloading' }> | undefined
  if (d) {
    if (baseTitle === null) baseTitle = document.title
    const pct = d.total > 0 ? Math.min(99, Math.floor((d.loaded / d.total) * 100)) : 0
    document.title = `(${pct}%) ${baseTitle}`
  } else if (baseTitle !== null) {
    document.title = baseTitle
    baseTitle = null
  }
}
