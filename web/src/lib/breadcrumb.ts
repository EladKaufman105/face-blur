// Breadcrumbs for a detection the browser closed (lib/crashmark.ts): while it runs, a small record of where it is (backend, level, phase, frame, side, rate,
// workers, memory where the browser tells) is kept in localStorage, about once a second. When the page comes back after a kill, the crash report on the home
// screen carries the last one, so the tester's copy says where the page died. Numbers and words only: no file name, no frame, no face. Pure apart from the
// storage and the clock it is given (tests/breadcrumb.cjs).
import { storageKey } from './channel.ts'

const KEY = 'crumb'
/** At most one write a second for the same phase; a new phase is written at once. */
export const CRUMB_EVERY_MS = 1000
/** A record nobody has touched for this long, with no live page behind it, is a page that was closed. */
export const CRUMB_STALE_MS = 20_000

export interface Crumb {
  /** The page that wrote it (a random number per page load), so a second tab's live record is not taken for a dead one. */
  sid: string
  /** When the detection started, and when this record was written (ms since 1970). */
  at: number
  upd: number
  mode: string
  mb: number
  /** 'webgpu' | 'wasm' (what runs now). */
  backend: string
  /** The low-memory level (0 normal, 1 profile, 2 after a kill). */
  level: number
  /** Detection: boot, model load, session create, check, detect loop, tiles, verify, grouping, thumbs, done (the worker's own words for the steps in between). Speech: speech audio, speech download, speech session create, speech recognize. */
  phase: string
  /** The frame index and its time in the video (s) at the detect loop. */
  frame?: number
  /** With a frame: how many there are (speech: the 30-second windows). */
  n?: number
  /** Progress 0..1 of the phase (speech: the sound, the download). */
  p?: number
  t?: number
  /** The fine pass's long side (px) and its rate (a second). */
  side?: number
  rate?: number
  /** Detector sessions / workers alive (RetinaFace's pool, YuNet's worker or stream). */
  workers?: number
  /** Counters of the detect loop's sub-steps, so the phase shows when the check, the verify or the tiles had run. */
  chk?: number
  ver?: number
  til?: number
  /** Seconds since the detection started. */
  el: number
  /** performance.memory (Chromium only), MB: used / total / limit. */
  mem?: [number, number, number]
}

type Store = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>
const store = (): Store | null => { try { return typeof localStorage === 'undefined' ? null : localStorage } catch { return null } }
export const pageId = Math.random().toString(36).slice(2, 10)

export function memoryMB(): [number, number, number] | undefined {
  try {
    const m = (performance as any).memory
    if (m && typeof m.usedJSHeapSize === 'number') return [Math.round(m.usedJSHeapSize / 1048576), Math.round(m.totalJSHeapSize / 1048576), Math.round(m.jsHeapSizeLimit / 1048576)]
  } catch {}
  return undefined
}

const num = (v: unknown): number | undefined => (typeof v === 'number' && Number.isFinite(v) ? v : undefined)
const word = (v: unknown, n = 30): string => (typeof v === 'string' ? v.replace(/[^\w .:/+\-]/g, '').slice(0, n) : '?')

/** A record read back: only the fields it knows, words cut short, so a broken or foreign value is never a message. */
export function clean(raw: unknown): Crumb | null {
  if (!raw || typeof raw !== 'object') return null
  const r = raw as Record<string, unknown>
  const at = num(r.at), upd = num(r.upd)
  if (at === undefined || upd === undefined) return null
  const c: Crumb = { sid: word(r.sid, 12), at, upd, mode: word(r.mode, 20), mb: num(r.mb) ?? 0, backend: word(r.backend, 10), level: num(r.level) ?? 0, phase: word(r.phase, 40), el: num(r.el) ?? 0 }
  for (const k of ['frame', 'n', 'p', 't', 'side', 'rate', 'workers', 'chk', 'ver', 'til'] as const) { const v = num(r[k]); if (v !== undefined) (c as any)[k] = v }
  if (Array.isArray(r.mem) && r.mem.length === 3 && r.mem.every((x) => typeof x === 'number' && Number.isFinite(x))) c.mem = [r.mem[0], r.mem[1], r.mem[2]]
  return c
}

export function saveCrumb(c: Crumb, s: Store | null = store()): void {
  try { s?.setItem(storageKey(KEY), JSON.stringify(c)) } catch {}
}
export function clearCrumb(s: Store | null = store()): void {
  try { s?.removeItem(storageKey(KEY)) } catch {}
}
/** The last record, left as it is. */
export function readCrumb(s: Store | null = store()): Crumb | null {
  try {
    const raw = s?.getItem(storageKey(KEY))
    return raw ? clean(JSON.parse(raw)) : null
  } catch { return null }
}
/** The last record, taken out. */
export function takeCrumb(s: Store | null = store()): Crumb | null {
  const c = readCrumb(s)
  clearCrumb(s)
  return c
}
/** A record of a page that is gone: another page's, not touched for [CRUMB_STALE_MS] (a second tab that still runs keeps touching its own). */
export function orphanCrumb(now = Date.now(), s: Store | null = store(), me = pageId): Crumb | null {
  const c = readCrumb(s)
  if (!c || c.sid === me || now - c.upd < CRUMB_STALE_MS) return null
  clearCrumb(s)
  return c
}

/** One line for the report (the crash report's text). */
export function crumbText(c: Crumb): string {
  const p = [`backend ${c.backend}`, `level ${c.level}`, `phase "${c.phase}"`]
  if (c.frame !== undefined) p.push(`${c.n !== undefined ? 'window' : 'frame'} ${c.frame}${c.n !== undefined ? ' of ' + c.n : ''}${c.t !== undefined ? ` (${c.t.toFixed(1)} s of the video)` : ''}`)
  if (c.p !== undefined) p.push(`${Math.round(c.p * 100)}% of the phase`)
  if (c.side !== undefined) p.push(`fine side ${c.side}`)
  if (c.rate !== undefined) p.push(`rate ${c.rate.toFixed(1)}/s`)
  if (c.workers !== undefined) p.push(`workers ${c.workers}`)
  if (c.chk !== undefined || c.ver !== undefined || c.til !== undefined) p.push(`check ${Math.round(c.chk ?? 0)} ms, verify ${Math.round(c.ver ?? 0)} ms, tiles ${Math.round(c.til ?? 0)} ms (totals so far)`)
  p.push(`${c.el.toFixed(0)} s after the start`)
  p.push(c.mem ? `JS heap ${c.mem[0]}/${c.mem[1]} MB (limit ${c.mem[2]})` : 'no memory figure from this browser')
  return `last breadcrumb: ${p.join(', ')}`
}

/** The writer of one detection: [update] keeps the record fresh (throttled), [end] takes it away. */
export function crumbWriter(info: { at: number; mode: string; mb: number; level: number }, now: () => number = Date.now, s: Store | null = store()) {
  let last = 0, lastPhase = ''
  const cur: Partial<Crumb> = {}
  return {
    update(p: Partial<Crumb> & { phase: string }) {
      Object.assign(cur, p)
      const t = now()
      if (p.phase === lastPhase && t - last < CRUMB_EVERY_MS) return
      lastPhase = p.phase
      last = t
      saveCrumb({ sid: pageId, at: info.at, upd: t, mode: info.mode, mb: info.mb, level: info.level, backend: cur.backend ?? '?', phase: cur.phase!, frame: cur.frame, n: cur.n, p: cur.p, t: cur.t, side: cur.side, rate: cur.rate, workers: cur.workers, chk: cur.chk, ver: cur.ver, til: cur.til, el: Math.max(0, (t - info.at) / 1000), mem: memoryMB() }, s)
    },
    // Only the record this job wrote (a record of another job that took the line since is left).
    end() { const c = readCrumb(s); if (!c || (c.at === info.at && c.sid === pageId)) clearCrumb(s) },
  }
}
