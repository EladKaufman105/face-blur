// "Run detection again": what happens to the blurs when a second detection of the same video comes
// in. Pure (no browser, no worker), imported by tests/rerun.cjs; the app's twin is
// analysis/RerunMerge.kt (same rules, same IoU: SAME_FACE_IOU on at least half the shared frames).
//
//  - Add: every blur there stays exactly as it is (manual ones, edited ones, turned-off ones). A face
//    the new run found is added only if it isn't mostly the face of a blur already there. Never fewer.
//  - Replace: the blurs the detector made and the user never touched are taken out and the new run's
//    come in. Manual blurs, and automatic ones the user changed or turned off, stay (the new run's
//    face that is mostly one of those is not added twice).
import type { Analysis, Det, Track } from './types'
import { trackBoxes } from './boxes.ts'
import { SAME_FACE_IOU, sameFace } from './sensitivity.ts'
import { iou } from './fusion.ts'
import { joinReducedBy } from './reducedby.ts'
import { nextPerson } from './reid.ts'

export type RerunMode = 'add' | 'replace'

/** The remembered choice's key (shared/prefs/choices.json). */
export const RERUN_KEY = 'rerun.merge'

/** A blur the user made or changed: it is never taken away by a re-run. */
export const isEdited = (t: Track, off: ReadonlySet<number>): boolean => !!t.manual || !!t.edited || t.scale !== undefined || off.has(t.id)

export type Merged = {
  tracks: Track[]
  /** Blurs turned off (kept ones, and new ones that come in off). */
  off: Set<number>
  /** The new run's blurs that came in, under their new ids. */
  added: Track[]
  /** The old blurs that went out (Replace). */
  removed: Track[]
  /** A new blur's id -> the id it had in the new run (to find its picture). */
  from: Map<number, number>
}

const lastOf = (t: Track) => t.first + t.boxes.length / 4 - 1

/** The box [t] shows on frame [i] (its size as the user set it), or null outside its frames. */
function shownBox(t: Track, i: number): Det | null {
  const k = i - t.first
  if (k < 0 || k * 4 >= t.boxes.length) return null
  const sc = t.scale ?? 1
  return { cx: t.boxes[k * 4], cy: t.boxes[k * 4 + 1], w: t.boxes[k * 4 + 2] * sc, h: t.boxes[k * 4 + 3] * sc, score: 0, verify: 0 }
}

/** [t] with the boxes it shows (its size as the user set it), to compare with a found face. */
function shownTrack(t: Track): Track {
  const sc = t.scale ?? 1
  if (sc === 1) return t
  const boxes = new Float32Array(t.boxes)
  for (let k = 0; k < boxes.length; k += 4) { boxes[k + 2] *= sc; boxes[k + 3] *= sc }
  return { ...t, boxes }
}

/** Whether the matching blur nearest in time to frames [a]..[b] is turned off (a tie with one that is on counts as on). */
function nearestIsOff(same: Track[], off: ReadonlySet<number>, a: number, b: number): boolean {
  const gap = (m: Track) => (lastOf(m) < a ? a - lastOf(m) : m.first > b ? m.first - b : 0)
  const best = Math.min(...same.map(gap))
  return same.filter((m) => gap(m) === best).every((m) => off.has(m.id))
}

/**
 * The blurs after a re-run. No blur there is ever changed (Replace only takes out the automatic ones nobody edited). A found face that
 * is no blur's comes in whole. A found face that is a blur's (same face) comes in only for the frames no matching blur has a box on the
 * face (IoU over SAME_FACE_IOU with the box it really shows there: a blur that drifted off covers nothing there), as new automatic
 * blurs, one per run of frames; a run is turned off only if the nearest matching blur in time is. New blurs get ids above every old id,
 * so an undo that brings back an old one never clashes.
 */
export function mergeRerun(existing: Track[], off: ReadonlySet<number>, found: Track[], mode: RerunMode, firstId = 0): Merged {
  const keep = mode === 'add' ? existing : existing.filter((t) => isEdited(t, off))
  const removed = existing.filter((t) => !keep.includes(t))
  let id = Math.max(existing.reduce((m, t) => Math.max(m, t.id), -1) + 1, firstId)
  const added: Track[] = []
  const from = new Map<number, number>()
  const newOff = new Set<number>()
  // The fresh run's people are keyed by its own track ids: re-keyed above every key the kept blurs have, so a new face never joins an old person.
  const base = nextPerson(keep)
  const keys = new Map<number, number>()
  const personFor = (f: Track): number | undefined => {
    if (f.person === undefined) return undefined
    if (!keys.has(f.person)) keys.set(f.person, base + keys.size)
    return keys.get(f.person)
  }
  for (const f of found) {
    // (The boxes a blur shows, its size as set: as the app compares them.)
    const same = keep.filter((k) => sameFace(shownTrack(k), f))
    if (same.length === 0) {
      // (Its guessed boxes come with it.)
      const tr = { ...f, id: id++, person: personFor(f) }
      added.push(tr)
      from.set(tr.id, f.id)
      continue
    }
    let run: number[] = [], runOff = false
    const flush = () => {
      if (!run.length) return
      const first = run[0], n = run.length
      const tr: Track = { ...f, id: id++, person: personFor(f), first, boxes: f.boxes.slice((first - f.first) * 4, (first - f.first + n) * 4), best: Math.min(first + n - 1, Math.max(first, f.best)) }
      added.push(tr)
      from.set(tr.id, f.id)
      if (runOff) newOff.add(tr.id)
      run = []
    }
    for (let i = f.first; i <= lastOf(f); i++) {
      const fb = shownBox(f, i)!
      const fbRaw = { ...fb, w: f.boxes[(i - f.first) * 4 + 2], h: f.boxes[(i - f.first) * 4 + 3] }
      const onFace = (k: Track) => { const b = shownBox(k, i); return !!b && iou(b, fbRaw) > SAME_FACE_IOU }
      const offHere = nearestIsOff(same, off, i, i)
      if (same.some((k) => !off.has(k.id) && onFace(k)) || (offHere && same.some(onFace))) { flush(); continue }
      if (run.length && (offHere !== runOff || i !== run[run.length - 1] + 1)) flush()
      runOff = offHere
      run.push(i)
    }
    flush()
  }
  // A frame a blur that was on covered never comes back turned off: where only a turned-off blur is there now, the old box stays, on.
  const allOff = new Set([...off, ...newOff])
  const result = [...keep, ...added]
  const covers = (t: Track, i: number, b: Det) => trackBoxes(t, i).some(([cx, cy, w, h]) => iou({ cx, cy, w: w * (t.scale ?? 1), h: h * (t.scale ?? 1), score: 0, verify: 0 }, b) > SAME_FACE_IOU)
  for (const r of removed) {
    if (off.has(r.id)) continue
    const runs = [r, ...(r.guess ?? [])]
    for (const g of runs) {
      let from = -1
      const n = g.boxes.length / 4
      for (let k = 0; k <= n; k++) {
        const i = g.first + k
        const b = k < n ? { cx: g.boxes[k * 4], cy: g.boxes[k * 4 + 1], w: g.boxes[k * 4 + 2], h: g.boxes[k * 4 + 3], score: 0, verify: 0 } : null
        const back = !!b && !result.some((t) => !allOff.has(t.id) && covers(t, i, b)) && result.some((t) => allOff.has(t.id) && covers(t, i, b))
        if (back && from < 0) from = k
        if (!back && from >= 0) {
          const tr: Track = { id: id++, first: g.first + from, boxes: g.boxes.slice(from * 4, k * 4), best: g.first + from, ...(r.scale !== undefined ? { scale: r.scale } : {}) }
          added.push(tr)
          result.push(tr)
          from = -1
        }
      }
    }
  }
  const gone = new Set(removed.map((t) => t.id))
  return {
    tracks: result,
    off: new Set([...[...off].filter((x) => !gone.has(x)), ...newOff]),
    added, removed, from,
  }
}

/**
 * The flags of the detection after a re-run (what the notices, the check screen and a batch read).
 * Replace: the new run's own. Add: the stricter of the two (a notice either run had stays), and the
 * higher sensitivity. Never fewer warnings than the blurs deserve.
 */
export function mergeFlags(old: Analysis, fresh: Analysis, mode: RerunMode): Pick<Analysis, 'lowConfidence' | 'reduced' | 'reducedBy' | 'fast' | 'selfie' | 'sensitive' | 'sensitivity'> {
  if (mode === 'replace') {
    return { lowConfidence: fresh.lowConfidence, reduced: fresh.reduced, reducedBy: fresh.reducedBy, fast: fresh.fast, selfie: fresh.selfie, sensitive: fresh.sensitive, sensitivity: fresh.sensitivity }
  }
  const flag = (a?: boolean, b?: boolean) => (a || b ? true : undefined)
  return {
    lowConfidence: Math.max(old.lowConfidence ?? 0, fresh.lowConfidence ?? 0) || undefined,
    reduced: flag(old.reduced, fresh.reduced),
    reducedBy: joinReducedBy(old.reducedBy ?? (old.reduced ? 'slow' : undefined), fresh.reducedBy ?? (fresh.reduced ? 'slow' : undefined)),
    fast: flag(old.fast, fresh.fast),
    selfie: flag(old.selfie, fresh.selfie),
    sensitive: flag(old.sensitive, fresh.sensitive),
    sensitivity: Math.max(old.sensitivity ?? 0, fresh.sensitivity ?? 0) || undefined,
  }
}

/** The two runs have the same frames (a re-run of one file does): no track needs moving. */
export function sameFrames(a: Float64Array, b: Float64Array): boolean {
  if (a.length !== b.length) return false
  for (let i = 0; i < a.length; i++) if (Math.abs(a[i] - b[i]) > 1e-4) return false
  return true
}

function nearest(times: Float64Array, x: number): number {
  let lo = 0, hi = times.length - 1
  if (hi < 0) return 0
  while (lo < hi) {
    const mid = (lo + hi) >> 1
    if (times[mid] < x) lo = mid + 1
    else hi = mid
  }
  return lo > 0 && x - times[lo - 1] <= times[lo] - x ? lo - 1 : lo
}

/** [t] on another run's frames: each new frame takes the box of the nearest old one (when the two runs' frame times differ). */
export function resample(t: Track, from: Float64Array, to: Float64Array): Track {
  const n = t.boxes.length / 4
  if (n === 0 || to.length === 0 || from.length === 0) return t
  const old = (i: number) => Math.min(n - 1, Math.max(0, i - t.first))
  const first = nearest(to, from[Math.min(from.length - 1, t.first)])
  const last = Math.max(first, nearest(to, from[Math.min(from.length - 1, t.first + n - 1)]))
  const boxes = new Float32Array((last - first + 1) * 4)
  for (let j = first; j <= last; j++) {
    const k = old(nearest(from, to[j]))
    boxes.set(t.boxes.subarray(k * 4, k * 4 + 4), (j - first) * 4)
  }
  return {
    ...t, ...(t.seen ? { seen: t.seen.map((i) => nearest(to, from[Math.min(from.length - 1, i)])) as [number, number] } : {}), first, boxes, best: Math.min(last, Math.max(first, nearest(to, from[Math.min(from.length - 1, t.best)]))),
    ...(t.guess ? { guess: t.guess.map((r) => resample({ id: t.id, best: r.first, ...r }, from, to)).map((r) => ({ first: r.first, boxes: r.boxes })) } : {}),
  }
}
