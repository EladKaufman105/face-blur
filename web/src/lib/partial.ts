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
  /** The first frame of this chunk (a run posts its cover in chunks: only the frames made since the last post; 0 starts it again). */
  from: number
  /** Frame from+k has boxes [start[k], start[k+1]); the chunk holds start.length - 1 frames. */
  start: Int32Array
  boxes: Float32Array
}

/** The cover's boxes of frame [f] in the chunks of a run (null: no chunk holds the frame, it is not final: the preview covers it whole). */
export function coverAt(chunks: readonly Cover[] | null, f: number): Float32Array | null {
  if (!chunks) return null
  for (let c = chunks.length - 1; c >= 0; c--) {
    const ch = chunks[c], k = f - ch.from
    if (k >= 0 && k + 1 < ch.start.length) return ch.boxes.subarray(ch.start[k] * 4, ch.start[k + 1] * 4)
  }
  return null
}

/** The chunks of one run: a chunk that starts at frame 0 starts the cover again. */
export function addCover(chunks: Cover[], c: Cover): Cover[] {
  return c.from === 0 ? [c] : [...chunks, c]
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

interface Pt { f: number; x: number; y: number; w: number; h: number; size: number }

/** What a run keeps of its cover between two calls: the frames up to [last] are final (they read detections up to the link gap after them, all in), so they are made once; [sent]: posted. */
export interface CoverCache { fps: number; floor: number; last: number; sent: number; start: number[]; out: number[] }
export const newCoverCache = (): CoverCache => ({ fps: 0, floor: 0, last: -1, sent: -1, start: [], out: [] })

/** The most pairs one frame is made of before it is covered by one blob over all of them (a crowd). */
const MAX_PAIRS = 400

/**
 * The cover of frames 0..[last]: for each frame, the boxes (grown) of every detection within the tracker's hold of it, and for EVERY pair of detections, one before and one
 * after the frame, within the link gap (in frames) and with no cut between them, the box between them at the frame: whatever their distance, speed or size (the tracker's
 * own gates are not read: a pan that speeds up, a face that is found much later, nothing of the kind can take a link out of the cover). Detections of the same place are thinned
 * first (the later one stands for the earlier before the frame, the earlier for the later after it: the growth covers the little they differ); a box inside a bigger one of the
 * same frame is dropped; a frame with more than MAX_PAIRS pairs is covered by one ellipse around all of them. [floor]: the lowest score of any detection the result can use.
 * With a [cache], only the frames after the cache's are made, and only the frames not posted yet are returned (a chunk).
 */
export function coverBoxes(o: { n: number; dets: Map<number, Det[]>; extra?: Map<number, Det[]>; cuts: number[]; fps: number; aspect: number; last: number; floor: number }, cache: CoverCache = newCoverCache()): Cover {
  const { n, aspect, floor } = o
  if (cache.fps !== o.fps || cache.floor !== floor) { cache.fps = o.fps; cache.floor = floor; cache.last = -1; cache.sent = -1; cache.start = []; cache.out = [] }
  const reach = trackerReach(o.fps * MARGIN_FPS)
  const gap = reach.linkFrames + 1, hold = reach.holdFrames + 2
  const cuts = [...new Set(o.cuts.filter((c) => c > 0 && c < n))].sort((a, b) => a - b)
  const shot = (f: number) => { let s = 0; for (const c of cuts) { if (c <= f) s = c; else break } return s }
  const from = cache.last + 1
  const lo = Math.max(0, from - gap), hi = Math.min(n - 1, o.last + gap)
  const pts: Pt[][] = Array.from({ length: n }, () => [])
  const add = (m: Map<number, Det[]> | undefined) => {
    if (!m) return
    for (const [i, ds] of m) {
      if (i < lo || i > hi) continue
      for (const d of ds) if (d.score >= floor) pts[i].push({ f: i, x: d.cx, y: d.cy * aspect, w: d.w, h: d.h * aspect, size: Math.max(d.w, d.h * aspect) })
    }
  }
  add(o.dets)
  add(o.extra)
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
    if (ta.length * tb.length > MAX_PAIRS) {
      // A crowd: one ellipse around the boxes of all of them (the ellipse of a rectangle's corners is the rectangle grown by the square root of 2).
      let x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity
      for (const p of [...ta, ...tb]) { x0 = Math.min(x0, p.x - (p.w * GROW) / 2); x1 = Math.max(x1, p.x + (p.w * GROW) / 2); y0 = Math.min(y0, p.y - (p.h * GROW) / 2); y1 = Math.max(y1, p.y + (p.h * GROW) / 2) }
      cand.push([(x0 + x1) / 2, (y0 + y1) / 2 / aspect, (x1 - x0) * Math.SQRT2, ((y1 - y0) / aspect) * Math.SQRT2])
    } else {
      for (const a of ta) {
        for (const b of tb) {
          if (b.f - a.f > gap) continue
          const t = (f - a.f) / (b.f - a.f)
          cand.push([a.x + (b.x - a.x) * t, (a.y + (b.y - a.y) * t) / aspect, (a.w + (b.w - a.w) * t) * GROW, ((a.h + (b.h - a.h) * t) / aspect) * GROW])
        }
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
  // The chunk: the frames not posted yet.
  const first = cache.sent + 1
  const frames = Math.max(0, cache.last - first + 1)
  const base = frames ? cache.start[first] : cache.out.length / 4
  const start = new Int32Array(frames + 1)
  for (let k = 0; k < frames; k++) start[k] = cache.start[first + k] - base
  start[frames] = cache.out.length / 4 - base
  const boxes = Float32Array.from(cache.out.slice(base * 4))
  cache.sent = cache.last
  return { from: first, start, boxes }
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
