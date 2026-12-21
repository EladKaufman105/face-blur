// Face detection that the browser ended by closing the page. WebKit (every iPhone browser) kills a tab that uses too much memory without
// a word: the page just loads again, on the home screen, as if nothing had happened. So the analysis leaves a note in the tab's
// session storage while it runs and takes it out when it ends (done, failed, cancelled) or the page is left on purpose (pagehide). A
// note still there when the page starts means the page was closed under the analysis: the home screen says so (and what to try).
// (lib/breadcrumb.ts keeps where it was, for the report.) Nothing is sent anywhere; the note never leaves the tab. Pure apart from the storage it is given (tests/crashmark.cjs).

import { clearCrumb } from './breadcrumb.ts'

const KEY = 'onit.analysis.running'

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
  try { s?.setItem(KEY, JSON.stringify(n)) } catch {}
}

/** The analysis ended or the page is left on purpose: no note. */
export function clearAnalysis(s = store()): void {
  try { s?.removeItem(KEY) } catch {}
}

/** The note an earlier page of this tab left (the analysis it was running when the page was closed), taken out; null if none. */
export function takeInterrupted(s = store()): RunNote | null {
  try {
    const raw = s?.getItem(KEY)
    if (raw === null || raw === undefined) return null
    s!.removeItem(KEY)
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
  addEventListener('pagehide', () => { clearAnalysis(); clearCrumb() })
}
