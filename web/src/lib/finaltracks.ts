// The finished detection's tracks, made by one function in every mode. Pure (no browser).
import { coverHoles } from './cover.ts'
import { track } from './tracker.ts'
import { combineTracks, selfieThreshold, thresholds, widen } from './sensitivity.ts'
import type { Det, Track } from './types'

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
  /** Those of [cuts] after which the frames' shapes are the same (lib/cuts.ts): the coverage may run over them (lib/cover.ts). */
  softCuts?: number[]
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
  const soft = (o.softCuts ?? []).filter((c) => o.cuts.includes(c))
  const isSoft = new Set(soft)
  const loose = soft.length ? pipeline({ ...o, cuts: o.cuts.filter((c) => !isSoft.has(c)) }) : null
  // Extra coverage of holes, once, last: it only adds to what the pipeline made.
  return coverHoles(pipeline(o), loose, o.dets, o.cuts, soft, o.fps, o.aspect)
}

function pipeline(o: FinalIn): Track[] {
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

/** The faces of a detection that is over, shown while the run goes on to group them: the result's own tracks, over its frames' times (seconds). */
export interface Found {
  times: Float64Array
  tracks: Track[]
}
