// When a video's faces are worth another look: the editor's notice and a batch's flag.
import type { Det, Track } from './types'

/** Detection ran lighter than the full one (on this device, or fast or selfie detection): the whole video is worth a look. */
export const isPartial = (a: { reduced?: boolean; fast?: boolean; selfie?: boolean }): boolean => !!a.reduced || !!a.fast || !!a.selfie

/**
 * A video whose faces are to be checked: it has suspected holes (lib/holes.ts, [places] of them), or detection ran lighter. A face
 * that was found and is blurred is no reason, however weak its detections were.
 */
export const isLowConfidence = (a: { reduced?: boolean; fast?: boolean; selfie?: boolean }, places = 0): boolean => places > 0 || isPartial(a)

/**
 * How many automatic face tracks have no clear detection behind them (the best detection inside
 * the track's box, or its re-check, scored under [clear]): faces to look at again. As the app's
 * BatchMath.lowConfidenceTracks, whose flag a batch shows.
 */
export function lowConfidenceTracks(tracks: Track[], dets: Map<number, Det[]>, clear = 0.8): number {
  let low = 0
  for (const t of tracks) {
    if (t.manual) continue
    let best = 0
    const n = t.boxes.length / 4
    for (let k = 0; k < n; k++) {
      const ds = dets.get(t.first + k)
      if (!ds) continue
      const cx = t.boxes[k * 4], cy = t.boxes[k * 4 + 1], w = t.boxes[k * 4 + 2], h = t.boxes[k * 4 + 3]
      for (const d of ds) {
        const inside = Math.abs(d.cx - cx) <= Math.max(w, d.w) * 0.75 && Math.abs(d.cy - cy) <= Math.max(h, d.h) * 0.75
        // A re-check counts only for a detection the default tracker counts (from 0.4): the ones under it are re-checked only
        // with a sensitivity above 0, which must never hide a track from the flag.
        if (inside) best = Math.max(best, d.score, d.score >= 0.4 ? d.verify : 0)
      }
    }
    if (best < clear) low++
  }
  return low
}
