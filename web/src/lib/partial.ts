// The faces found so far, for the preview of a detection that is still running (the editor plays the video meanwhile). Pure (no browser): tests/partialtracks.cjs runs it in Node.
//
// What the preview may show of a detection that is not finished is bounded by one rule: never less blur than the finished detection will give that frame.
//  1. The final tracks are made by ONE function, [finalTracks], that the worker calls for the result too (every mode: normal, extended, a sensitivity above 0, selfie), at the
//     frame rate the result tracks with ([trackFps] of the container's own frame times, known before the first frame is decoded). The preview runs it over the detections so far.
//  2. A safety cover ([coverBoxes]) for the frames a later detection or a different link can still change: every raw detection of any level (weak extras included) is blurred
//     where it is, held a little, and along every line a track could join it to another detection of the next link gap (the tracker's own limits, in frames, with a margin).
//     The result's boxes are interpolations of detections joined that way (then smoothed), so they are inside the cover; the cover is over-blurred (grown 1.8x), never under.
//  3. Only the frames older than the open tail ([openTailFrames]) are shown: a detection not in yet can still change a frame within it. Frames after `until` stay covered, whole.
//  4. A frame is as old as the oldest detection still on its way (a pool answers in any order): nothing after it is counted.
import { openTailFrames, track, trackerReach } from './tracker.ts'
import { combineTracks, selfieThreshold, thresholds, widen } from './sensitivity.ts'
import type { Det, Track } from './types'

/** The boxes (cx, cy, w, h as fractions of the frame, 4 floats each) the preview must blur on top of the tracks, by frame: frame f has boxes [start[f], start[f+1]). */
export interface Cover {
  start: Int32Array
  boxes: Float32Array
}

export interface Provisional {
  /** The frames' times so far (seconds). */
  times: Float64Array
  /** The tracks over them (frame numbers are the index into [times]). */
  tracks: Track[]
  /** The safety cover over the same frames (null: none, the final tracks themselves, Infinity). */
  cover: Cover | null
  /** The preview shows frames shown at or before this time (seconds); Infinity: the detection is over, these are the final tracks. */
  until: number
}

/** The frame rate the finished detection tracks with (the median of the frame gaps, 5 to 240). [times] in any order. */
export function trackFps(times: ArrayLike<number>, n: number, nominal: number): number {
  const ts = Array.prototype.slice.call(times, 0, n) as number[]
  ts.sort((a, b) => a - b)
  const diffs: number[] = []
  for (let i = 1; i < ts.length; i++) if (ts[i] > ts[i - 1]) diffs.push(ts[i] - ts[i - 1])
  diffs.sort((a, b) => a - b)
  return Math.min(240, Math.max(5, diffs.length ? 1 / diffs[diffs.length >> 1] : nominal))
}

export interface FinalIn {
  n: number
  dets: Map<number, Det[]>
  /** The faces only a lower threshold finds (a sensitivity above 0, extended detection's tiles, selfie's pool), by frame. */
  extra?: Map<number, Det[]>
  cuts: number[]
  fps: number
  aspect: number
  /** Extended detection. */
  sensitive: boolean
  sensitivity: number
  /** Selfie detection (its own thresholds for the extras, no extended). */
  selfie?: boolean
}

/**
 * The result's tracks: the one pipeline of the finished detection, whatever the mode. The default tracks as they are; a sensitivity above 0 adds step by step the faces the lower
 * thresholds make (lib/sensitivity.ts); extended detection at sensitivity 0 adds its tiles' faces at the default thresholds.
 */
export function finalTracks(o: FinalIn): Track[] {
  const { n, dets, cuts, fps, aspect } = o
  const extra = o.extra ?? new Map<number, Det[]>()
  const selfie = !!o.selfie
  const sensitive = selfie ? false : o.sensitive
  let tracks = track(n, dets, cuts, fps, aspect, sensitive)
  const withExtras = (level: number) => {
    const thr = thresholds(level)
    // (Selfie's extras come from a fixed pool: each step takes those over its own BlazeFace threshold.)
    const min = selfie ? selfieThreshold(level) : thr.cut
    const all = new Map(dets)
    for (const [i, ex] of extra) {
      const more = ex.filter((d) => d.score >= min)
      if (more.length) all.set(i, [...(all.get(i) ?? []), ...more])
    }
    return track(n, all, cuts, fps, aspect, sensitive, thr)
  }
  if (o.sensitivity > 0 && extra.size > 0) tracks = widen(tracks, o.sensitivity, withExtras)
  else if (sensitive && extra.size > 0) tracks = combineTracks(tracks, withExtras(0))
  return tracks
}

const GROW = 1.8
const MARGIN_FPS = 1.15

interface Pt { f: number; x: number; y: number; w: number; h: number; size: number; v: number }

/** What a run keeps of its cover between two calls: the frames up to [last] are final (they read detections up to the link gap after them, all in), so they are made once. */
export interface CoverCache { fps: number; floor: number; last: number; start: number[]; out: number[] }
export const newCoverCache = (): CoverCache => ({ fps: 0, floor: 0, last: -1, start: [], out: [] })

/**
 * The cover of frames 0..[last]: for each frame, the boxes (grown) of every detection within the tracker's hold of it, and, for every pair of detections one before and one after
 * the frame that a track could join (within the link gap, no cut between, near enough for the link gate with its velocity guess, or the merge and absorb distances, a size
 * ratio the tracker accepts), the box between them at the frame. Detections of the same place are thinned first (the later one stands for the earlier before the frame, the
 * earlier for the later after it: the growth covers the little they differ), a box inside a bigger one of the same frame is dropped. [floor]: the lowest score of any detection
 * the result can use. With a [cache], only the frames after the cache's are made.
 */
export function coverBoxes(o: { n: number; dets: Map<number, Det[]>; extra?: Map<number, Det[]>; cuts: number[]; fps: number; aspect: number; last: number; floor: number }, cache: CoverCache = newCoverCache()): Cover {
  const { n, aspect, floor } = o
  if (cache.fps !== o.fps || cache.floor !== floor) { cache.fps = o.fps; cache.floor = floor; cache.last = -1; cache.start = []; cache.out = [] }
  const reach = trackerReach(o.fps * MARGIN_FPS)
  const gap = reach.linkFrames + 1, hold = reach.holdFrames + 2
  const cuts = [...new Set(o.cuts.filter((c) => c > 0 && c < n))].sort((a, b) => a - b)
  const shot = (f: number) => { let s = 0; for (const c of cuts) { if (c <= f) s = c; else break } return s }
  const from = cache.last + 1
  const lo = Math.max(0, from - 2 * gap - 1), hi = Math.min(n - 1, o.last + gap)
  const pts: Pt[][] = Array.from({ length: n }, () => [])
  const add = (m: Map<number, Det[]> | undefined) => {
    if (!m) return
    for (const [i, ds] of m) {
      if (i < lo || i > hi) continue
      for (const d of ds) if (d.score >= floor) pts[i].push({ f: i, x: d.cx, y: d.cy * aspect, w: d.w, h: d.h * aspect, size: Math.max(d.w, d.h * aspect), v: -1 })
    }
  }
  add(o.dets)
  add(o.extra)
  // The fastest way a detection came to be (the tracker predicts the next position from the last two of a tracklet, at most predFrames ahead): from the detections before it a link could come from.
  const speed = (a: Pt): number => {
    if (a.v >= 0) return a.v
    let v = 0
    for (let j = Math.max(lo, a.f - reach.linkFrames); j < a.f; j++) {
      for (const p of pts[j]) {
        const dist = Math.hypot(a.x - p.x, a.y - p.y)
        if (dist <= p.size * (reach.gate + reach.gatePerS * ((a.f - j) / (o.fps * MARGIN_FPS))) * 2) v = Math.max(v, dist / (a.f - j))
      }
    }
    return (a.v = v)
  }
  const joins = (a: Pt, b: Pt): boolean => {
    const k = b.f - a.f
    const gs = k / o.fps
    const dist = Math.hypot(b.x - a.x, b.y - a.y)
    const link = a.size * (reach.gate + reach.gatePerS * gs) + speed(a) * Math.min(k, reach.predFrames) + 0.1 * a.size
    const lim = Math.max(link, reach.mergeDist * a.size, reach.absorbDist * a.size) * 1.25
    const r = Math.max(a.w, b.w) / Math.max(1e-6, Math.min(a.w, b.w))
    return dist <= lim && r < reach.sizeRatio * 1.25
  }
  // Two detections of the same place: the growth (0.4 of a size on each side) covers what the one differs from the other.
  const near = (p: Pt, q: Pt) => Math.hypot(p.x - q.x, p.y - q.y) < 0.25 * Math.max(p.size, q.size) && Math.max(p.w, q.w) / Math.max(1e-6, Math.min(p.w, q.w)) < 1.15
  const thin = (list: Pt[], latestFirst: boolean) => {
    const sorted = [...list].sort((a, b) => (latestFirst ? b.f - a.f : a.f - b.f))
    const kept: Pt[] = []
    for (const p of sorted) if (!kept.some((q) => near(p, q))) kept.push(p)
    return kept
  }
  const inside = (b: number[], c: number[]) => {
    // Whether the ellipse of box [b] is inside the ellipse of box [c] (16 points of its edge, a little in).
    const rx = c[2] / 2, ry = c[3] / 2
    if (b[2] > c[2] * 1.001 || b[3] > c[3] * 1.001) return false
    for (let k = 0; k < 16; k++) {
      const t = (k / 16) * Math.PI * 2
      const dx = (b[0] - c[0] + (Math.cos(t) * b[2]) / 2) / rx, dy = (b[1] - c[1] + (Math.sin(t) * b[3]) / 2) / ry
      if (dx * dx + dy * dy > 0.97) return false
    }
    return true
  }
  for (let f = from; f <= o.last && f < n; f++) {
    cache.start[f] = cache.out.length / 4
    const cand: number[][] = []
    const sf = shot(f)
    const hs: Pt[] = [], A: Pt[] = [], B: Pt[] = []
    for (let j = Math.max(0, f - gap); j <= Math.min(n - 1, f + gap); j++) {
      for (const p of pts[j]) {
        if (Math.abs(j - f) <= hold) hs.push(p)
        if (shot(j) !== sf) continue
        if (j <= f) A.push(p)
        else B.push(p)
      }
    }
    for (const p of thin(hs, true)) cand.push([p.x, p.y / aspect, p.w * GROW, (p.h / aspect) * GROW])
    const ta = thin(A, true), tb = thin(B, false)
    for (const a of ta) {
      for (const b of tb) {
        if (b.f - a.f > gap || !joins(a, b)) continue
        const t = (f - a.f) / (b.f - a.f)
        cand.push([a.x + (b.x - a.x) * t, (a.y + (b.y - a.y) * t) / aspect, (a.w + (b.w - a.w) * t) * GROW, ((a.h + (b.h - a.h) * t) / aspect) * GROW])
      }
    }
    // The biggest first; one inside a kept one is not needed (a grid of the kept ones finds the neighbours).
    cand.sort((p, q) => q[2] * q[3] - p[2] * p[3])
    const kept: number[][] = []
    const grid = new Map<number, number[][]>()
    const cell = (x: number, y: number) => Math.floor(x * 16) * 64 + Math.floor(y * 16)
    for (const c of cand) {
      let dup = false
      const cx = Math.floor(c[0] * 16), cy = Math.floor(c[1] * 16)
      for (let gx = cx - 1; gx <= cx + 1 && !dup; gx++) for (let gy = cy - 1; gy <= cy + 1 && !dup; gy++) {
        for (const k of grid.get(gx * 64 + gy) ?? []) if (Math.abs(c[0] - k[0]) <= k[2] / 2 && Math.abs(c[1] - k[1]) <= k[3] / 2 && inside(c, k)) { dup = true; break }
      }
      if (dup) continue
      kept.push(c)
      const key = cell(c[0], c[1])
      const l = grid.get(key)
      if (l) l.push(c); else grid.set(key, [c])
    }
    for (const k of kept) cache.out.push(k[0], k[1], k[2], k[3])
  }
  cache.last = Math.max(cache.last, Math.min(o.last, n - 1))
  const start = new Int32Array(cache.last + 2)
  for (let f = 0; f <= cache.last; f++) start[f] = cache.start[f]
  start[cache.last + 1] = cache.out.length / 4
  return { start, boxes: Float32Array.from(cache.out) }
}

/**
 * The preview's tracks over frames 0..[frontier] ([frontier]: the newest frame whose detection, and every one before it, is in), at [fps] (the result's own, from the
 * container). Null when there is nothing to show yet. `until`: the newest frame's time less the open tail; its `cover` holds the frames up to it.
 */
export function partialTracks(o: Omit<FinalIn, 'n'> & { times: ArrayLike<number>; frontier: number; fps: number }, cache?: CoverCache): Provisional | null {
  const n = Math.min(o.frontier + 1, o.times.length)
  const tail = openTailFrames(o.fps * MARGIN_FPS)
  if (n < 2) return null
  const last = n - 1 - tail
  const tracks = finalTracks({ ...o, n })
  const k = o.selfie ? selfieThreshold(o.sensitivity) : 1
  const floor = Math.min(thresholds(o.sensitivity).cut, k)
  const cover = last >= 0 ? coverBoxes({ n, dets: o.dets, extra: o.extra, cuts: o.cuts, fps: o.fps, aspect: o.aspect, last, floor }, cache) : null
  const times = Float64Array.from(Array.prototype.slice.call(o.times, 0, n) as number[])
  return { times, tracks, cover, until: last >= 0 ? times[last] : -Infinity }
}

/** Whether the preview may show a frame at [time] (seconds) of a detection with [p] so far: it must be no newer than the newest frame of [p] less its open tail. */
export function frameFinal(p: Pick<Provisional, 'until'> | null, time: number): boolean {
  return !!p && time <= p.until
}
