// The faces found so far, for the preview of a detection that is still running (the editor plays the video meanwhile). Pure (no browser): tests/playdet.cjs runs it in Node.
//
// What the preview may show of a detection that is not finished is bounded by one rule: never less blur than the finished detection will give that frame.
//  - The tracks are made by the tracker's own code over the detections so far: as the result makes them, and again with every tracklet counted as a face (`loose`). A face the
//    whole video accepts later is already blurred by the second (the result only ever has fewer blurs than the two together, never a face they lack); the lower thresholds and extra
//    detections of a sensitivity or an extended detection are in when the run has them.
//  - Only the frames older than the open tail (OPEN_TAIL_S) are shown: a later detection can still change a frame within it (a gap bridged, two tracks joined, an end
//    held, the smoothing). Frames after `until` stay covered, whole.
//  - A frame is as old as the oldest detection still on its way (a pool answers in any order): nothing after it is counted.
import { OPEN_TAIL_S, track } from './tracker.ts'
import { thresholds } from './sensitivity.ts'
import type { Det, Track } from './types'

export interface Provisional {
  /** The frames' times so far (seconds). */
  times: Float64Array
  /** The tracks over them (frame numbers are the index into [times]). */
  tracks: Track[]
  /** The preview shows frames shown at or before this time (seconds); Infinity: the detection is over, these are the final tracks. */
  until: number
}

/** The frame rate the finished detection tracks with (the median of the frame gaps, 5 to 240). */
export function trackFps(times: ArrayLike<number>, n: number, nominal: number): number {
  const diffs: number[] = []
  for (let i = 1; i < n; i++) if (times[i] > times[i - 1]) diffs.push(times[i] - times[i - 1])
  diffs.sort((a, b) => a - b)
  return Math.min(240, Math.max(5, diffs.length ? 1 / diffs[diffs.length >> 1] : nominal))
}

/**
 * The tracks over frames 0..[frontier] ([frontier]: the newest frame whose detection, and every one before it, is in). [extra]: the faces only a lower threshold finds
 * (a sensitivity above 0, or extended detection's tiles), taken from [extraMin] on. Null when there is nothing to show yet.
 */
export function partialTracks(o: { times: ArrayLike<number>; dets: Map<number, Det[]>; extra?: Map<number, Det[]>; extraMin?: number; cuts: number[]; frontier: number; aspect: number; sensitive: boolean; sensitivity: number; nominal: number }): Provisional | null {
  const n = Math.min(o.frontier + 1, o.times.length)
  if (n < 2) return null
  const thr = thresholds(o.sensitivity)
  let dets = o.dets
  if (o.extra && o.extra.size > 0) {
    const min = o.extraMin ?? thr.cut
    dets = new Map(o.dets)
    for (const [i, extra] of o.extra) {
      if (i >= n) continue
      const more = extra.filter((d) => d.score >= min)
      if (more.length) dets.set(i, [...(dets.get(i) ?? []), ...more])
    }
  }
  const fps = trackFps(o.times, n, o.nominal)
  // What the finished detection will have there if nothing more is found (the tracks as they are made), and what it may still add (a tracklet with too little evidence yet, counted
  // as a face): both are blurred. The second alone would join weak tracklets the result keeps apart, and move a smoothed box a little; the first alone lacks a face that is accepted later.
  const sure = track(n, dets, o.cuts, fps, o.aspect, o.sensitive, thr)
  const maybe = track(n, dets, o.cuts, fps, o.aspect, o.sensitive, thr, true)
  const tracks = [...sure, ...maybe.map((t, k) => ({ ...t, id: sure.length + k }))]
  return { times: Float64Array.from(Array.prototype.slice.call(o.times, 0, n) as number[]), tracks, until: o.times[n - 1] - OPEN_TAIL_S }
}

/** Whether the preview may show a frame at [time] (seconds) of a detection with [p] so far: it must be no newer than the newest frame of [p] less its open tail. */
export function frameFinal(p: Pick<Provisional, 'until'> | null, time: number): boolean {
  return !!p && time <= p.until
}
