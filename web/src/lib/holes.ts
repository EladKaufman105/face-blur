// Suspected holes: places where a face may have gone unblurred, told to the person after the detection. A face track stops inside
// the picture and a like face starts near there a little later, in the same shot, with nothing covering the way between. As the
// app's analysis/Holes.kt; both read shared/vectors/tracker/holes.json.
import type { Track } from './types'
// The values: shared/detect/detect.json (generated).
import {
  HOLE_DIST as DIST, HOLE_MAX_GAP_S as MAX_GAP_S, HOLE_MERGE_S as MERGE_S, HOLE_MIN_GAP_S as MIN_GAP_S, HOLE_MIN_SIZE as MIN_SIZE,
  HOLE_MIN_TRACK_S as MIN_TRACK_S, HOLE_SIZE_RATIO as SIZE_RATIO, TRACK_BRIDGE_EDGE as EDGE,
} from '../gen/detect.ts'

/**
 * The first unblurred frame of each suspected hole, ascending. [tracks]: the blurs as they are now (a blur by hand covers, but
 * never starts or ends a hole). [cuts]: first frames of the shots. [aspect]: height / width.
 */
export function holes(tracks: readonly Pick<Track, 'first' | 'boxes' | 'manual'>[], cuts: readonly number[], fps: number, aspect: number): number[] {
  // A box in width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
  const box = (t: Pick<Track, 'boxes'>, k: number) => ({ x: t.boxes[k * 4], y: t.boxes[k * 4 + 1] * aspect, w: t.boxes[k * 4 + 2], h: t.boxes[k * 4 + 3] * aspect })
  const inside = (b: ReturnType<typeof box>) => b.x - b.w / 2 >= EDGE && b.x + b.w / 2 <= 1 - EDGE && b.y - b.h / 2 >= EDGE && b.y + b.h / 2 <= aspect - EDGE
  const len = (t: Pick<Track, 'boxes'>) => t.boxes.length / 4
  const long = tracks.filter((t) => !t.manual && len(t) >= MIN_TRACK_S * fps)
  const found: number[] = []
  for (const a of long) {
    const end = a.first + len(a) - 1
    const la = box(a, len(a) - 1)
    if (!inside(la)) continue
    const size = Math.max(la.w, la.h)
    const back = long.some((b) => {
      const gap = b.first - end - 1
      if (b === a || gap < MIN_GAP_S * fps || gap > MAX_GAP_S * fps) return false
      if (cuts.some((c) => c > end && c <= b.first)) return false
      const fb = box(b, 0)
      const r = fb.w / la.w
      if (!inside(fb) || r <= 1 / SIZE_RATIO || r >= SIZE_RATIO || Math.max(la.w, fb.w) < MIN_SIZE * Math.max(1, aspect)) return false
      if (Math.hypot(la.x - fb.x, la.y - fb.y) > size * DIST) return false
      // Another blur on the way for half of the time or more: the face is covered (or was another one).
      return !tracks.some((o) => {
        if (o === a || o === b) return false
        let on = 0
        for (let f = end + 1; f < b.first; f++) {
          const k = f - o.first
          if (k < 0 || k >= len(o)) continue
          const d = box(o, k), u = (f - end) / (gap + 1)
          if (Math.hypot(d.x - (la.x + (fb.x - la.x) * u), d.y - (la.y + (fb.y - la.y) * u)) < size) on++
        }
        return on * 2 >= gap
      })
    })
    if (back) found.push(end + 1)
  }
  found.sort((x, y) => x - y)
  return found.filter((f, i) => i === 0 || f - found[i - 1] > MERGE_S * fps)
}
