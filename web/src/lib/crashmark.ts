// Face detection that the browser ended by closing the page. WebKit (every iPhone browser) kills a tab that uses too much memory without
// a word: the page just loads again, on the home screen, as if nothing had happened. So the analysis leaves a note in the tab's
// session storage while it runs and takes it out when it ends (done, failed, cancelled) or the page is left on purpose (pagehide). A
// note still there when the page starts means the page was closed under the analysis: the home screen says so (and what to try).
// (lib/breadcrumb.ts keeps where it was, for the report.) Nothing is sent anywhere; the note never leaves the tab. Pure apart from the storage it is given (tests/crashmark.cjs).

import { clearCrumb } from './breadcrumb.ts'

const KEY = 'onit.analysis.running'
// Subtitles (an iPhone or iPad only) have a note of their own: the two jobs take turns there, and neither may overwrite or clear the other's.
const KEY_SPEECH = 'onit.analysis.speech'
const keyOf = (job: 'faces' | 'speech') => (job === 'speech' ? KEY_SPEECH : KEY)

/** The storage the note is kept in; null where there is none (private windows, blocked storage). */
function store(): Pick<Storage, 'getItem' | 'setItem' | 'removeItem'> | null {
  try {
    return typeof sessionStorage === 'undefined' ? null : sessionStorage
  } catch {
    return null
  }
}

export interface RunNote {
  /** When the analysis started (ms since 1970). */
  at: number
  /** The detection mode (normal, extended, fast, selfie) and the video's size in MB: what the details say. */
  mode: string
  mb: number
}

/** Notes that an analysis is running. */
export function markAnalysis(n: RunNote, s = store()): void {
  try { s?.setItem(keyOf(n.mode === 'speech' ? 'speech' : 'faces'), JSON.stringify(n)) } catch {}
}

/** The note of the run that started at [at], if it is still the one there (a run that took the line since keeps its own). */
export function clearAnalysisIf(at: number, s = store(), job: 'faces' | 'speech' = 'faces'): void {
  try {
    const raw = s?.getItem(keyOf(job))
    if (raw && (JSON.parse(raw) as Partial<RunNote>).at === at) s!.removeItem(keyOf(job))
  } catch {}
}

/** The analysis ended or the page is left on purpose: no note. */
export function clearAnalysis(s = store(), job: 'faces' | 'speech' = 'faces'): void {
  try { s?.removeItem(keyOf(job)) } catch {}
}

/** The note an earlier page of this tab left (the analysis it was running when the page was closed), taken out; null if none. */
export function takeInterrupted(s = store()): RunNote | null {
  // Both notes are taken out; the job that was really running is the one reported (they never run together: the faces' note is made once its job holds the line).
  const faces = takeNote(KEY, s), speech = takeNote(KEY_SPEECH, s)
  return faces ?? speech
}

function takeNote(key: string, s: Pick<Storage, 'getItem' | 'removeItem'> | null): RunNote | null {
  try {
    const raw = s?.getItem(key)
    if (raw === null || raw === undefined) return null
    s!.removeItem(key)
    const n = JSON.parse(raw) as Partial<RunNote>
    if (typeof n.at !== 'number' || !Number.isFinite(n.at)) return null
    return { at: n.at, mode: typeof n.mode === 'string' ? n.mode.slice(0, 20) : '?', mb: typeof n.mb === 'number' && Number.isFinite(n.mb) ? n.mb : 0 }
  } catch {
    return null
  }
}

let installed = false
/** A page left on purpose (a reload, a link, closing the tab) fires pagehide; a page the browser killed does not. */
export function installAnalysisMark(): void {
  if (installed || typeof addEventListener === 'undefined') return
  installed = true
  addEventListener('pagehide', () => { clearAnalysis(undefined, 'faces'); clearAnalysis(undefined, 'speech'); clearCrumb() })
}
