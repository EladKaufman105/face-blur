// Suspected holes: places where a face may have gone unblurred, told to the person after the detection. A face track stops inside
// the picture and a like face starts near there a little later, in the same shot, with nothing covering the way between; or a
// stretch is covered only by guessed boxes (lib/cover.ts) for long. As the app's analysis/Holes.kt; both read
// shared/vectors/tracker/holes.json.
import type { Track } from './types'
// The values: shared/detect/detect.json (generated).
import {
  HOLE_DIST as DIST, HOLE_GUESS_S as GUESS_S, HOLE_LONG_TRACK_S as LONG_S, HOLE_MAX_GAP_S as MAX_GAP_S, HOLE_MERGE_S as MERGE_S, HOLE_MIN_GAP_S as MIN_GAP_S,
  HOLE_MIN_SIZE as MIN_SIZE, HOLE_MIN_TRACK_S as MIN_TRACK_S, HOLE_SIZE_RATIO as SIZE_RATIO, TRACK_BRIDGE_EDGE as EDGE,
} from '../gen/detect.ts'

type Blur = Pick<Track, 'first' | 'boxes' | 'manual' | 'guess'>

/**
 * The first frame of each suspected hole, ascending. [tracks]: the blurs that are on, as they are now (a blur by hand covers,
 * but never starts or ends a hole). [cuts]: first frames of the shots (the hard cuts only). [aspect]: height / width.
 */
export function holes(tracks: readonly Blur[], cuts: readonly number[], fps: number, aspect: number): number[] {
  // A box in width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
  const box = (t: Pick<Track, 'boxes'>, k: number) => ({ x: t.boxes[k * 4], y: t.boxes[k * 4 + 1] * aspect, w: t.boxes[k * 4 + 2], h: t.boxes[k * 4 + 3] * aspect })
  const inside = (b: ReturnType<typeof box>) => b.x - b.w / 2 >= EDGE && b.x + b.w / 2 <= 1 - EDGE && b.y - b.h / 2 >= EDGE && b.y + b.h / 2 <= aspect - EDGE
  const len = (t: Pick<Track, 'boxes'>) => t.boxes.length / 4
  /** Whether a blur's own box (or, with [guessed], a guessed one too) is on frame [f] within [reach] of (x, y). */
  const near = (o: Blur, f: number, x: number, y: number, reach: number, guessed: boolean) => (guessed ? [o, ...(o.guess ?? [])] : [o]).some((r) => {
    const k = f - r.first
    if (k < 0 || k >= len(r)) return false
    const d = box(r, k)
    return Math.hypot(d.x - x, d.y - y) < reach
  })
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
      // A face followed for long is one, however small: half the size is enough.
      const least = (Math.max(len(a), len(b)) >= LONG_S * fps ? MIN_SIZE / 2 : MIN_SIZE) * Math.max(1, aspect)
      if (!inside(fb) || r <= 1 / SIZE_RATIO || r >= SIZE_RATIO || Math.max(la.w, fb.w) < least) return false
      if (Math.hypot(la.x - fb.x, la.y - fb.y) > size * DIST) return false
      // Covered on the way for half of the time or more: another blur (or a face), or guessed boxes.
      let on = 0
      for (let f = end + 1; f < b.first; f++) {
        const u = (f - end) / (gap + 1)
        const x = la.x + (fb.x - la.x) * u, y = la.y + (fb.y - la.y) * u
        if (tracks.some((o) => (o !== a && o !== b && near(o, f, x, y, size, true)) || (o.guess ?? []).some((g) => near({ first: g.first, boxes: g.boxes }, f, x, y, size, false)))) on++
      }
      return on * 2 < gap
    })
    if (back) found.push(end + 1)
  }
  // Long stretches that only guessed boxes cover.
  for (const t of tracks) {
    for (const g of t.guess ?? []) {
      let from = -1
      for (let k = 0; k <= len(g); k++) {
        const f = g.first + k
        let bare = false
        if (k < len(g)) {
          const d = box(g, k)
          bare = !tracks.some((o) => near(o, f, d.x, d.y, Math.max(d.w, d.h), false))
        }
        if (bare && from < 0) from = f
        if (!bare && from >= 0) {
          if (f - from >= GUESS_S * fps) found.push(from)
          from = -1
        }
      }
    }
  }
  found.sort((x, y) => x - y)
  return found.filter((f, i) => i === 0 || f - found[i - 1] > MERGE_S * fps)
}

// The places the person has been to, or closed the notice on. A place is its first frame, give or take [MERGE_S]: a fix or an
// undo moves places about, so they are never counted by their number.
const same = (a: number, b: number, fps: number) => Math.abs(a - b) <= MERGE_S * fps

/** The [places] not seen yet. */
export const unseen = (places: readonly number[], seen: readonly number[], fps: number): number[] => places.filter((p) => !seen.some((s) => same(p, s, fps)))

/** [seen] without the places that are no more: one that comes back (an undo, a blur deleted) is said again. */
export const stillThere = (seen: readonly number[], places: readonly number[], fps: number): number[] => seen.filter((s) => places.some((p) => same(p, s, fps)))

/** The place to go to next: the first of [open] after [last] (the one gone to before), else the first. */
export const nextPlace = (open: readonly number[], last: number): number | undefined => open.find((p) => p > last) ?? open[0]
