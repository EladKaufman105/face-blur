// The workers' jobs as promises, and a template's processing of one video with no screen (the
// batch, and "blur and save" with a template): the same steps the editor's panels run -
// find the faces, create the subtitles, change the voice and clean the sound, cut the pauses and
// filler words, find the people for the background, steady the picture - then export.
import { atShownTimes } from './shownexport'
import './exportparity-en'
import type { Analysis, Track } from './types'
import type { AnalyzeMessage, AnalyzeRequest, AnalyzeWarm } from '../workers/analyze.worker'
import type { AudioMessage, AudioRequest } from '../workers/audio.worker'
import type { FollowMessage, FollowRequest } from '../workers/follow.worker'
import type { PictureMessage, PictureRequest } from '../workers/picture.worker'
import { confirmSpeech, releaseSpeechForExport, SpeechAborted, SpeechError, speechEnvelope, transcribeFile, type SpeechStatus } from './speech'
import type { ExportMessage } from '../workers/export.worker'
import { exportRequest, type ExportJob } from './exportjob'
import { dropCutWords, shownText, wordsToCues, type Cue, type Word } from './subtitles'
import { addCuts, CutMap, type Range } from './cutmap'
import { isFiller } from './silence'
import { cleanupOn, type Cleanup } from './cleanup'
import type { VoiceFx } from './voice'
import { ASPECT_RATIO, cropFraction, reframePath, steady, type Steady } from './camera'
import type { PeopleMasks } from './background'
import { exportOptionsOf, hasProcessing, styleOf, type TemplateSettings } from './template'
import { t } from '../i18n'
import { translateCues, translateNote } from './translate'
import { releaseMedia } from './mediarelease'
import type { Found } from './finaltracks'
import type { AnalysisStats } from './analysis-stats'
import { groupWithDetection } from './identity'
import { effect } from '@preact/signals'
import { crumbWriter } from './breadcrumb'
import { bgRunning, detectBackend, lowMemoryDevice, heavy, heavyJobs, lowLevel, lowMemory, noteDetectionOk, onQuiet, onSpeechStart, profileOf } from './lowmem'
import { endTask, setTask } from './tasks'

/** A job that was stopped (skipped or cancelled). */
export class Aborted extends Error {
  constructor() { super('aborted') }
}

/** A step that failed, with its code ('no-audio' when the video has no sound). */
export class StepError extends Error {
  constructor(message: string, readonly code = 'failed') { super(message) }
}

const forcedBackend = () => {
  const b = new URLSearchParams(location.search).get('backend')
  return b === 'wasm' || b === 'webgpu' ? b : undefined
}

/** Runs one worker job: [handle] settles it from the worker's messages; [signal] stops it (the worker is ended). */
function run<T, M>(make: () => Worker, start: (w: Worker) => void, handle: (m: M, ok: (v: T) => void, fail: (e: Error) => void) => void, signal?: AbortSignal): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    if (signal?.aborted) return reject(new Aborted())
    const w = make()
    const end = () => { signal?.removeEventListener('abort', onAbort); w.terminate() }
    const onAbort = () => { end(); reject(new Aborted()) }
    signal?.addEventListener('abort', onAbort)
    w.onmessage = (e: MessageEvent<M>) => handle(e.data, (v) => { end(); resolve(v) }, (err) => { end(); reject(err) })
    w.onerror = (e) => { end(); reject(new StepError(e.message || 'error')) }
    w.onmessageerror = () => { end(); reject(new StepError('error')) }
    start(w)
  })
}

/** The frames' times, the frame rate and the codec (from the packets, no decoding). */
export function frameTimes(file: File, signal?: AbortSignal) {
  return run<{ times: Float64Array; fps: number; codec: string }, FollowMessage>(
    () => new Worker(new URL('../workers/follow.worker.ts', import.meta.url), { type: 'module' }),
    (w) => w.postMessage({ type: 'times', file } satisfies FollowRequest),
    (m, ok, fail) => { if (m.type === 'times') ok(m); else if (m.type === 'error') fail(new StepError(m.message)) },
    signal,
  )
}

/** The video's displayed size, from the browser's own player. */
export function videoSize(file: File): Promise<[number, number] | null> {
  return new Promise((resolve) => {
    const v = document.createElement('video')
    const url = URL.createObjectURL(file)
    const done = (r: [number, number] | null) => { URL.revokeObjectURL(url); releaseMedia(v); resolve(r) }
    v.preload = 'metadata'
    v.muted = true
    v.onloadedmetadata = () => done(v.videoWidth > 0 ? [v.videoWidth, v.videoHeight] : null)
    v.onerror = () => done(null)
    v.src = url
  })
}

/** The main pointer is touch (a phone or tablet, also with the browser's desktop site, whose user agent says nothing of it). */
function touchPrimary(): boolean {
  try {
    return matchMedia('(pointer: coarse)').matches || (navigator.maxTouchPoints > 1 && !matchMedia('(any-pointer: fine)').matches)
  } catch {
    return false
  }
}

/** For tests, on localhost only: ?detect=yunet:0,side:640,rate:5 pins detection (no YuNet, a 640 px fine pass, 5 detections a second), with no pacing; reid:1 groups the faces into people as the page does by default (a pinned detection does not, so the tests of the numbers stay as they were); reduced:1 starts it in the reduced mode (and more, as the analyze worker's Tune says). */
function tuneFromUrl(): AnalyzeRequest['tune'] {
  // Only on this computer (the tests' server): on the site it would weaken detection with a link.
  if (location.hostname !== 'localhost' && location.hostname !== '127.0.0.1') return undefined
  const q = new URLSearchParams(location.search).get('detect')
  if (!q) return undefined
  const kv = Object.fromEntries(q.split(',').map((p) => p.split(':')))
  return { yunet: kv.yunet !== '0', ...(Number(kv.side) ? { side: Number(kv.side) } : {}), ...(Number(kv.rate) ? { rate: Number(kv.rate) } : {}), ...(Number(kv.ynrate) ? { ynrate: Number(kv.ynrate) } : {}), ...(kv.stream === '0' ? { stream: false } : {}), reid: kv.reid === '1', ...(kv.reduced === '1' ? { reduced: true } : {}), ...(kv.dump === '1' ? { dump: true } : {}), ...(kv.tiles === '0' ? { tiles: false } : {}), ...(Number(kv.delay) > 0 ? { delay: Number(kv.delay) } : {}), ...(kv.padverify === '1' || kv.padverify === '0' ? { padverify: kv.padverify === '1' } : {}), ...(kv.nativefail !== undefined && Number.isFinite(Number(kv.nativefail)) ? { nativefail: Number(kv.nativefail) } : {}), ...(kv.nativehang !== undefined && Number.isFinite(Number(kv.nativehang)) ? { nativehang: Number(kv.nativehang) } : {}) }
}

/** What the editor shows of a detection while it runs (the batch passes none). */
export type FindHooks = {
  /** The detection holds the heavy-job line and is about to run (after any wait for subtitles). */
  onStart?: () => void
  /** The detection lets go of the heavy-job line (ended, failed or cancelled; also a run another one replaced): its crash note goes with the line, before the next job takes it. */
  onEnd?: () => void
  /** The engine's preparation: step [n] of 2 (files, start). */
  onStep?: (n: number) => void
  /** The video is read and the model loaded. */
  onReady?: (video: { width: number; height: number; fps: number; duration: number }, backend: string) => void
  /** The detection's live numbers (the stats panel). */
  onStats?: (stats: AnalysisStats, backend: string) => void
  /** The result's tracks, before the faces are grouped: the editor's preview shows them at once. */
  onFound?: (f: Found) => void
  /** The faces found are being compared to find the same person: its percent. */
  onGrouping?: (pct: number) => void
  /** The running detection's handle: [skipGrouping] ends only the grouping step (the faces found stay, ungrouped). */
  onControl?: (c: { skipGrouping: () => void }) => void
  /** The grouping was skipped because the rule (mobile data under "Wi-Fi only", or no network) said wait: it is tried again when the rule lets it. */
  onRuleSkip?: () => void
}

// ------------------------------------------------------------------ the detector prepared ahead

/**
 * A detection worker whose detector is being made already (the models' files, the runtime, the sessions): started when the editor opens,
 * so that turning blur on does not wait for them (about a minute on a phone). The first run takes it; a worker nobody takes is ended
 * after [WARM_KEEP_MS]. Only the detector is prepared: no video is read and nothing is detected before the person asks.
 */
let warmed: { worker: Worker; timer: number; settings: string } | null = null
/** A low-memory device that waits for the filmstrip to end before it prepares (the listener, so that it waits once). */
let retryWarm: (() => void) | null = null
/** The editor's face detections that are running: nothing is prepared then (that run makes its own detector). */
let editorRuns = 0
const WARM_KEEP_MS = 5 * 60_000
/** A low-memory device keeps a READY detector nobody took for this long only (an idle one holds ~125 MB of the tab: its models, the runtime and the sessions). */
const LOW_WARM_KEEP_MS = 30_000
/** The most a low-memory device waits for a detector to become ready before it ends it (the 'warmed' message starts the shorter keep above). */
const LOW_WARM_CAP_MS = 120_000

/** The settings a run is started with that the prepared detector depends on (the worker only takes it for the same ones). */
const warmSettings = () => ({ base: new URL('.', document.baseURI).href, backend: detectBackend(), workers: Number(new URLSearchParams(location.search).get('workers')) || undefined, touch: touchPrimary(), yunet: tuneFromUrl()?.yunet !== false, low: lowLevel() })

/** Whether the device can spare the memory for a detector that waits (a small phone starts it when asked, as before). */
function canPrepare(): boolean {
  const nav = navigator as any
  if (nav.connection?.saveData === true) return false
  const mem = nav.deviceMemory as number | undefined
  return mem === undefined || mem > 2
}

/** Starts preparing the detector (once; nothing if it is being or already is). Returns whether it started. */
export function prepareDetector(): boolean {
  if (warmed || editorRuns > 0 || typeof Worker === 'undefined' || !canPrepare()) return false
  if (lowMemory()) {
    // A low-memory device prepares only when nothing else heavy runs: not beside a speech recognition or a face detection (that run makes its own detector), and after the
    // filmstrip has been made (then it tries again).
    if (heavyJobs() > 0) return false
    if (bgRunning('thumbs')) {
      // (When the filmstrip ends it may start again in the same tick, for another step: look again a moment later, and keep waiting if it runs.)
      if (!retryWarm) retryWarm = onQuiet(() => {
        if (bgRunning('thumbs')) return
        setTimeout(() => { if (!retryWarm || bgRunning('thumbs')) return; retryWarm(); retryWarm = null; prepareDetector() }, 100)
      })
      return false
    }
  }
  try {
    const worker = new Worker(new URL('../workers/analyze.worker.ts', import.meta.url), { type: 'module' })
    const w = warmSettings()
    const low = lowMemory()
    worker.onmessage = (e: MessageEvent<AnalyzeMessage>) => {
      if (e.data.type === 'log' && location.hostname === 'localhost') console.log('ONIT analyze:', e.data.message)
      // A low-memory device keeps a prepared detector idle for [LOW_WARM_KEEP_MS] from the moment it is READY (making it can take most of a minute on a phone); until then only the longer cap above runs.
      if (e.data.type === 'warmed' && low && warmed?.worker === worker) {
        clearTimeout(warmed.timer)
        warmed.timer = window.setTimeout(dropDetector, LOW_WARM_KEEP_MS)
      }
    }
    worker.onerror = (e) => { e.preventDefault(); dropDetector() }
    worker.postMessage({ type: 'warm', ...w } satisfies AnalyzeWarm)
    warmed = { worker, timer: window.setTimeout(dropDetector, low ? LOW_WARM_CAP_MS : WARM_KEEP_MS), settings: JSON.stringify(w) }
    return true
  } catch {
    return false
  }
}

// Speech starting (a low-memory device waits for a running detection first, see lowmem.ts' heavy): a detector prepared ahead is ended, whichever screen asked.
// (Only on a low-memory device, where faces and speech take turns: elsewhere both fit, and the engine made ahead stays for the person who turns blur on next.)
onSpeechStart(() => { if (lowMemory()) dropDetector() })

/** Ends a prepared detector nobody took (the editor closed, the wait ran out, or something that needs the memory starts: an export, the speech recognition, a picture pass, a selfie run). */
export function dropDetector() {
  if (retryWarm) { retryWarm(); retryWarm = null }
  if (!warmed) return
  clearTimeout(warmed.timer)
  warmed.worker.terminate()
  warmed = null
}

/** The prepared worker if it is for these settings (a run takes it: it is no longer kept here), else null (a different one is ended). */
function takeDetector(): Worker | null {
  const w = warmed
  if (!w) return null
  clearTimeout(w.timer)
  warmed = null
  if (w.settings !== JSON.stringify(warmSettings())) { w.worker.terminate(); return null }
  return w.worker
}

/**
 * Faces found in [file]: what the analyzing screen did, with no screen. [onProgress]: 0..1. With [hooks] (the editor's background detection) it runs as that screen did:
 * the touch and test tuning, the same-person grouping when it is on and the mobile-data rule allows its model, and the log lines the tests read.
 */
export async function findFaces(file: File, sensitive: boolean, onProgress: (p: number) => void, signal?: AbortSignal, detect: { fast?: boolean; selfie?: boolean; sensitivity?: number } = {}, hooks?: FindHooks) {
  // On a low-memory device (lib/lowmem.ts) faces and speech take turns: each is a runtime with a heap of its own.
  const waitId = 'wait-faces'
  const free = await heavy(signal, undefined, (w, cancel) => { if (w) setTask({ id: waitId, kind: 'faces', label: t('מחכה לסיום זיהוי הדיבור…'), progress: null, waiting: true, onCancel: cancel }); else endTask(waitId) }).catch(() => { throw new Aborted() })
  let started = false
  try {
    // The line is held: now (not while waiting for it) the page notes that a detection runs (lib/crashmark.ts).
    started = true
    hooks?.onStart?.()
    const res = await findFacesNow(file, sensitive, onProgress, signal, detect, hooks)
    // A detection that ended well: a device that was stepped down after a kill gets the normal profile again.
    noteDetectionOk()
    return res
  } finally {
    // The note's life is the line's: gone before the next job (the subtitles) takes it.
    if (started) hooks?.onEnd?.()
    free()
  }
}

function findFacesNow(file: File, sensitive: boolean, onProgress: (p: number) => void, signal?: AbortSignal, detect: { fast?: boolean; selfie?: boolean; sensitivity?: number } = {}, hooks?: FindHooks) {
  let unwatch: (() => void) | null = null
  let worker: Worker | null = null
  if (hooks) editorRuns++
  const ruleSkip = () => { hooks?.onRuleSkip?.(); worker?.postMessage({ type: 'skipreid' }) }
  // Where the detection is, kept in the browser's storage for a report if the page is closed under it (lib/breadcrumb.ts; the editor's runs only).
  const crumbs = hooks && lowMemoryDevice() ? crumbWriter({ at: Date.now(), mode: detect.selfie ? 'selfie' : detect.fast ? 'fast' : sensitive ? 'extended' : 'normal', mb: Math.round(file.size / 1e5) / 10, level: lowLevel() }) : null
  crumbs?.update({ phase: 'boot', backend: detectBackend() ?? 'auto' })
  return run<{ analysis: Analysis; thumbs: (string | null)[]; ms: number; backend: string }, AnalyzeMessage>(
    () => {
      releaseSpeechForExport()
      // A selfie run has its own small detector and never uses the prepared one (RetinaFace and YuNet): ended, so that its memory is free for the run.
      if (detect.selfie) dropDetector()
      return (hooks && !detect.selfie ? takeDetector() : null) ?? new Worker(new URL('../workers/analyze.worker.ts', import.meta.url), { type: 'module' })
    },
    (w) => {
      const req: AnalyzeRequest = { file, ...(hooks?.onFound ? { early: true } : {}), sensitive, fast: detect.fast, selfie: detect.selfie, sensitivity: detect.sensitivity, base: new URL('.', document.baseURI).href, backend: detectBackend(), workers: Number(new URLSearchParams(location.search).get('workers')) || undefined, reid: groupWithDetection(), low: profileOf(lowLevel()) ? lowLevel() : undefined, leak: new URLSearchParams(location.search).get('leakcount') === '1' && ['localhost', '127.0.0.1'].includes(location.hostname) ? true : undefined, ...(hooks ? { touch: touchPrimary(), tune: tuneFromUrl() } : {}) }
      worker = w
      hooks?.onControl?.({ skipGrouping: () => w.postMessage({ type: 'skipreid' }) })
      // While the run goes the rule is watched: if it says wait (mobile data under "Wi-Fi only", offline, turned off) the grouping is skipped and its fetch aborted.
      let first = true
      unwatch = effect(() => { const ok = groupWithDetection(); if (first) { first = false; return } if (!ok) ruleSkip() })
      w.postMessage(req)
    },
    (m, ok, fail) => {
      if (m.type === 'log') {
        if (hooks) console.log('ONIT analyze:', m.message)
      } else if (m.type === 'crumb') {
        crumbs?.update(m.c)
      } else if (m.type === 'step') {
        hooks?.onStep?.(m.n)
      } else if (m.type === 'ready') {
        hooks?.onReady?.({ width: m.width, height: m.height, fps: m.fps, duration: m.duration }, m.backend)
      } else if (m.type === 'reid') {
        // "Grouping begins" (0 of 0): the rule is asked again now, before the model is fetched.
        if (m.total === 0 && m.done === 0) { if (groupWithDetection()) worker?.postMessage({ type: 'goreid' }); else ruleSkip() }
        hooks?.onGrouping?.(Math.min(99, Math.floor((m.done / Math.max(1, m.total)) * 100)))
      } else if (m.type === 'found') {
        hooks?.onFound?.({ times: m.times, tracks: m.tracks })
      } else if (m.type === 'progress') {
        onProgress(Math.min(1, m.done / Math.max(1, m.total)))
        hooks?.onStats?.(m.stats, m.backend)
        m.preview?.close()
      } else if (m.type === 'done') {
        const thumbs = m.thumbs.map((b) => {
          if (!b) return null
          const c = document.createElement('canvas')
          c.width = b.width
          c.height = b.height
          c.getContext('2d')!.drawImage(b, 0, 0)
          b.close()
          return c.toDataURL('image/jpeg', 0.85)
        })
        ok({ analysis: { times: m.times, width: m.width, height: m.height, fps: m.fps, tracks: m.tracks, cuts: m.cuts, softCuts: m.softCuts, lowConfidence: m.lowConfidence, reduced: m.reduced, reducedBy: m.reducedBy, fast: m.fast, selfie: m.selfie, sensitive: m.sensitive, sensitivity: m.sensitivity, reidPlan: m.reidPlan }, thumbs, ms: m.ms, backend: m.backend })
      } else if (m.type === 'error') fail(new StepError(m.message, m.code))
    },
    signal,
  ).finally(() => { unwatch?.(); crumbs?.end(); if (hooks) editorRuns-- })
}

/**
 * Speech in [file] as timed words. [onStatus]: where it is (the download, the loading, the
 * recognition and how far). When the model isn't in the browser yet the person is asked first.
 */
export async function transcribe(file: File, language: string | null, onStatus: (s: SpeechStatus) => void, signal?: AbortSignal) {
  // The speech model needs the memory: a detector prepared ahead and waiting is ended (turning blur on later makes its own, as before it was prepared).
  if (lowMemory()) dropDetector()
  try {
    const plan = await confirmSpeech(signal, language)
    if (!plan) throw new StepError(t('הורדת המודל לא אושרה'), 'declined')
    return (await transcribeFile(file, language, { plan, onStatus, signal })).words
  } catch (e) {
    if (e instanceof SpeechAborted) throw new Aborted()
    if (e instanceof SpeechError) throw new StepError(e.message, e.code)
    throw e
  }
}

/** The pauses longer than [minPause] seconds (not over [words]). */
export function findPauses(file: File, minPause: number, words: Range[], signal?: AbortSignal) {
  return run<Range[], AudioMessage>(
    () => new Worker(new URL('../workers/audio.worker.ts', import.meta.url), { type: 'module' }),
    (w) => w.postMessage({ type: 'silences', file, minPause, words } satisfies AudioRequest),
    (m, ok, fail) => { if (m.type === 'silences') ok(m.ranges); else if (m.type === 'error') fail(new StepError(m.message, m.code)) },
    signal,
  )
}

/** The sound with the voice change and the cleanup. */
export function processSound(file: File, voice: VoiceFx, clean: Cleanup, signal?: AbortSignal) {
  return run<{ rate: number; data: Float32Array; lufs: number | null; gainDb: number }, AudioMessage>(
    () => new Worker(new URL('../workers/audio.worker.ts', import.meta.url), { type: 'module' }),
    (w) => w.postMessage({ file, voice, bleeps: [], tone: true, clean } satisfies AudioRequest),
    (m, ok, fail) => { if (m.type === 'done') ok(m); else if (m.type === 'error') fail(new StepError(m.message, m.code)) },
    signal,
  )
}

/** One pass over the video: the camera's motion and cuts, and ([people]) where the people are. */
export function picturePass(file: File, times: Float64Array, people: boolean, onProgress: (p: number) => void, signal?: AbortSignal) {
  return run<{ times: Float64Array; fps: number; motion: Float32Array; cuts: number[]; masks: PeopleMasks | null }, PictureMessage>(
    () => { releaseSpeechForExport(); dropDetector(); return new Worker(new URL('../workers/picture.worker.ts', import.meta.url), { type: 'module' }) },
    (w) => {
      const req: PictureRequest = { file, times, people, model: new URL('models/people.onnx', document.baseURI).href, backend: forcedBackend() }
      w.postMessage(req)
    },
    (m, ok, fail) => {
      if (m.type === 'progress') onProgress(m.progress)
      else if (m.type === 'done') ok(m)
      else fail(new StepError(m.message))
    },
    signal,
  )
}

/** The export of [job]. [onFrame]: a small picture of a frame just made, now and then (the caller closes it). */
export function exportVideo(job: ExportJob, onProgress: (p: number) => void, onFrame?: (b: ImageBitmap) => void, signal?: AbortSignal) {
  return run<{ blob: Blob; ms: number }, ExportMessage>(
    () => { releaseSpeechForExport(); dropDetector(); return new Worker(new URL('../workers/export.worker.ts', import.meta.url), { type: 'module' }) },
    (w) => {
      exportRequest(job).then(({ req, transfer }) => { if (!signal?.aborted) w.postMessage(req, transfer) }).catch((e) => w.onerror?.(new ErrorEvent('error', { message: String(e?.message ?? e) })))
    },
    (m, ok, fail) => {
      if (m.type === 'progress') onProgress(m.progress)
      else if (m.type === 'frame') { if (onFrame) onFrame(m.bitmap); else m.bitmap.close() }
      else if (m.type === 'done') ok({ blob: m.blob, ms: m.ms })
      else if (m.type === 'error') fail(new StepError(m.message, m.code))
    },
    signal,
  )
}

// ------------------------------------------------------------------ a template's processing

/** What a template's processing found in a video. */
export type Processed = {
  analysis: Analysis
  thumbs: [number, string | null][]
  tracks: Track[]
  words: Word[]
  cues: Cue[]
  cuts: Range[]
  voice: { rate: number; data: Float32Array } | null
  picture: { motion: Float32Array; cuts: number[]; masks: PeopleMasks | null } | null
  steady: Steady | null
  path: { x: Float32Array; y: Float32Array } | null
  /** What could not be done (the video is still processed): said on the video, never skipped silently. */
  notes: string[]
  detectInfo: string
}

/** Where a step is, for the queue: its name and how far (0..1) in the video's whole work. */
export type Phase = 'read' | 'faces' | 'subtitles' | 'download' | 'translate' | 'sound' | 'picture' | 'export'

/** The share of a video's bar that each part takes. */
export function shares(s: TemplateSettings): { faces: number; processing: number; export: number } {
  // With no face blur the faces are not looked for at all: only the frames' times are read (a moment).
  const faces = s.blurOff ? 0.02 : 0.35
  const processing = s.createSubs ? 0.25 : hasProcessing(s) ? 0.08 : 0
  return { faces, processing, export: 1 - faces - processing }
}

const message = (e: unknown) => String((e as Error)?.message ?? e).slice(0, 160)

/**
 * Finds the faces and applies [s]'s processing to [file], step by step, each waited for. Steps
 * that fail leave a note and the rest goes on. [report]: the phase and the whole video's progress
 * (0..1, up to the end of the processing). Throws [Aborted] when [signal] stops it.
 */
export async function processVideo(file: File, s: TemplateSettings, report: (phase: Phase, progress: number, detail?: string) => void, signal?: AbortSignal): Promise<Processed> {
  const sh = shares(s)
  const notes: string[] = []

  // The faces (with no face blur: only the frames' times).
  let analysis: Analysis
  let thumbs: (string | null)[] = []
  let detectInfo = ''
  if (s.blurOff) {
    report('read', 0)
    const [ft, size] = await Promise.all([frameTimes(file, signal), videoSize(file)])
    if (!size) throw new StepError(t('לא ניתן לפתוח את הסרטון'))
    analysis = { times: ft.times, width: size[0], height: size[1], fps: ft.fps, tracks: [] }
    report('read', sh.faces)
  } else {
    report('faces', 0)
    const r = await findFaces(file, s.sensitive, (p) => report('faces', p * sh.faces), signal, { fast: s.fast, selfie: s.selfie, sensitivity: s.sensitivity })
    analysis = r.analysis
    thumbs = r.thumbs
    detectInfo = t('זמן עיבוד: %s', `${Math.round(r.ms / 1000)}s`)
  }
  const tracks = analysis.tracks
  const base = sh.faces
  const steps = (s.createSubs ? 1 : 0) + (s.voice !== 'none' || cleanupOn({ denoise: s.denoise, enhance: s.enhance, loud: s.loud }) ? 1 : 0) + (s.cutSilences || s.cutFillers ? 1 : 0) + ((s.background.fill !== 'none' && s.background.key === 'person') || s.stabilize > 0 ? 1 : 0)
  let stepNo = 0
  const within = (phase: Phase, p: number, detail?: string) => report(phase, base + sh.processing * ((stepNo + p) / Math.max(1, steps)), detail)

  // Subtitles first: filler words and the pauses read their word times.
  let words: Word[] = []
  let cues: Cue[] = []
  if (s.createSubs) {
    within('subtitles', 0)
    try {
      words = await transcribe(file, s.language, (st) => {
        if (st.stage === 'download') within('download', 0, `${Math.round(st.progress * 100)}%`)
        else if (st.stage === 'recognize') within('subtitles', st.progress)
        else within('subtitles', 0, st.stage === 'load' ? t('טוען את המודל…') : st.stage === 'fallback' ? t('עובר למעבד…') : undefined)
      }, signal)
      cues = wordsToCues(words, s.split.words, s.split.chars, videoEndOf(analysis), speechEnvelope(file))
      if (cues.length === 0) notes.push(t('לא נמצא דיבור בסרטון'))
      else if (s.burn === 'NONE') notes.push(t('הכתוביות נוצרו, אבל לא ייצרבו בסרטון (ההגדרה: בלי כתוביות בסרטון)'))
    } catch (e) {
      if (e instanceof Aborted) throw e
      notes.push((e as StepError).code === 'no-audio' ? t('לסרטון אין פס קול.') : t('הכתוביות לא נוצרו: %s', message(e)))
    }
    // The translation, as the app's template (into its language; an old one without: English, and English speech to Hebrew). The subtitles stay if it fails.
    if (s.translate && cues.length > 0) {
      try {
        within('translate', 1)
        cues = await translateCues(cues, s.language, (stage, p) => within('translate', 1, stage === 'download' ? t('מוריד את חבילת השפה… %d%', Math.round(p * 100)) : `${Math.round(p * 100)}%`), signal, s.translateTo)
      } catch (e) {
        if (signal?.aborted) throw new Aborted()
        notes.push(translateNote(e, cues.length))
      }
    }
    stepNo++
  }

  // Voice and the sound's cleanup (the loudness is measured on the cleaned sound).
  let voice: Processed['voice'] = null
  const clean: Cleanup = { denoise: s.denoise, enhance: s.enhance, loud: s.loud }
  if (s.voice !== 'none' || cleanupOn(clean)) {
    within('sound', 0)
    try {
      const r = await processSound(file, s.voice, clean, signal)
      voice = { rate: r.rate, data: r.data }
      if (s.loud && r.lufs === null) notes.push(t('לא נמצא דיבור למדידת העוצמה'))
    } catch (e) {
      if (e instanceof Aborted) throw e
      if ((e as StepError).code === 'no-audio') notes.push(t('אין סאונד בסרטון'))
      else if (s.voice !== 'none') {
        // A voice change is for anonymity: the video is never saved with the real voice.
        throw new StepError(t('שינוי הקול נכשל, ולכן הסרטון לא נשמר (כדי שהקול המקורי לא יישמר בטעות): %s', message(e)), 'voice-failed')
      } else notes.push(t('עיבוד הסאונד נכשל, והסרטון יישמר עם הסאונד המקורי: %s', message(e)))
    }
    stepNo++
  }

  // Cuts: the pauses, then the filler words.
  let cuts: Range[] = []
  if (s.cutSilences || s.cutFillers) {
    within('sound', 0)
    if (s.cutSilences) {
      try {
        const ranges = await findPauses(file, s.minPauseMs / 1000, words.map((w): Range => [w.start, Math.max(w.end, w.start + 0.08)]), signal)
        cuts = addCuts(cuts, ranges).ranges
      } catch (e) {
        if (e instanceof Aborted) throw e
        notes.push((e as StepError).code === 'undecodable' ? t('לא ניתן לפענח את הסאונד של הסרטון, ולכן לא נמצאו שתיקות') : t('אין סאונד בסרטון'))
      }
    }
    if (s.cutFillers) {
      if (words.length === 0) notes.push(t('אין כתוביות, אז לא נחתכו מילות מילוי'))
      else cuts = addCuts(cuts, words.filter((w) => isFiller(w.text)).map((w): Range => [w.start, Math.max(w.end, w.start + 0.08)])).ranges
    }
    stepNo++
  }

  // The people (for the background) and the camera's motion (to steady): one pass over the video.
  const people = s.background.fill !== 'none' && s.background.key === 'person'
  let picture: Processed['picture'] = null
  let times = analysis.times
  if (people || s.stabilize > 0) {
    within('picture', 0)
    try {
      const r = await picturePass(file, times, people, (p) => within('picture', p), signal)
      picture = { motion: r.motion, cuts: r.cuts, masks: r.masks }
      if (!times.length) { times = r.times; analysis = { ...analysis, times: r.times, fps: r.fps } }
    } catch (e) {
      if (e instanceof Aborted) throw e
      if (s.stabilize > 0) notes.push(t('הייצוב לא הופעל'))
    }
    stepNo++
  }
  const steadied = picture && s.stabilize > 0 ? steady(picture.motion, picture.cuts, analysis.height / analysis.width, analysis.fps, s.stabilize) : null
  if (picture && s.stabilize > 0 && !steadied) notes.push(t('הייצוב לא הופעל'))
  // (A people background without masks is not exported: batch.ts refuses it after saving the project, as the app's BatchRunner.)
  if (people && !picture?.masks) notes.push(t('זיהוי האנשים נכשל, אז הרקע לא הוחלף'))

  // A frame of another shape follows the faces.
  const [cw, ch] = cropFraction(analysis.width, analysis.height, ASPECT_RATIO[s.aspect])
  const path = s.aspect !== 'original' && times.length ? reframePath(times.length, tracks, analysis.cuts ?? picture?.cuts ?? [], analysis.fps, cw, ch) : null

  report('export', base + sh.processing)
  return {
    analysis, tracks, words, cues, cuts, voice, picture, steady: steadied, path, notes, detectInfo,
    thumbs: tracks.map((tr, k): [number, string | null] => [tr.id, thumbs[k] ?? null]),
  }
}

/** The export of [file] with what [p] found, as [s] says. */
/** Where the video ends, from its frames' times (s). */
const videoEndOf = (an: { times: ArrayLike<number>; fps: number }) => (an.times.length ? an.times[an.times.length - 1] + (an.fps > 0 ? 1 / an.fps : 0) : 0)

export function jobOf(file: File, s: TemplateSettings, p: Processed): ExportJob {
  const style = styleOf(s)
  const bg = s.background
  const usable = bg.fill !== 'none'
  return {
    file, times: p.analysis.times, tracks: p.tracks, look: s.look, width: p.analysis.width, height: p.analysis.height, sfx: [],
    watermark: s.watermark, cues: atShownTimes(dropCutWords(p.cues, new CutMap(p.cuts), p.words).map((c) => ({ ...c, text: shownText(c, c.text, style.show, style.maskBleeped !== false, false) })), p.cues, p.words, p.cuts, { shift: 0, noGaps: s.noGaps }, videoEndOf(p.analysis)), subStyle: style, words: p.words, voice: p.voice, anonymize: s.voice !== 'none', cuts: p.cuts, options: exportOptionsOf(s), standalone: true,
    picture: { background: usable ? bg : null, masks: bg.key === 'person' && bg.fill !== 'none' ? p.picture?.masks ?? null : null, steady: p.steady, path: p.path },
  }
}
