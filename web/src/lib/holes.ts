// Suspected holes: places where a face may have gone unblurred, told to the person after the detection. A face track stops inside
// the picture and a like face starts near there a little later, in the same shot, with the way between not covered; or a
// stretch is covered only by guessed boxes (lib/cover.ts) for long. As the app's analysis/Holes.kt; both read
// shared/vectors/tracker/holes.json.
import type { Track } from './types'
// The values: shared/detect/detect.json (generated).
import {
  HOLE_COVERED as COVERED, HOLE_DIST as DIST, HOLE_GUESS_S as GUESS_S, HOLE_LONG_TRACK_S as LONG_S, HOLE_MAX_GAP_S as MAX_GAP_S, HOLE_MERGE_S as MERGE_S,
  HOLE_MIN_GAP_S as MIN_GAP_S, HOLE_MIN_SIZE as MIN_SIZE, HOLE_MIN_TRACK_S as MIN_TRACK_S, HOLE_SAME_SPOT as SAME_SPOT, HOLE_SIZE_RATIO as SIZE_RATIO,
  HOLE_TOGETHER_S as TOGETHER_S, TRACK_BRIDGE_EDGE as EDGE,
} from '../gen/detect.ts'

type Blur = Pick<Track, 'first' | 'boxes' | 'manual' | 'guess' | 'scale'>

/**
 * One suspected hole: its first frame, the face's place then (width units: x and w by the width, y and size by the aspect too) and
 * [key], which names this hole alone (its first frame and spot): what has been seen is kept by it.
 */
export interface Hole { frame: number; x: number; y: number; size: number; key: number }

/** Holes told as one place: a frame to go to, and the keys that go with it (see [places] and [unseen]). */
export interface Place { frame: number; keys: number[] }

/** The points of a box that are looked at, as fractions of its size from its centre. */
const POINTS = [-0.4, -0.2, 0, 0.2, 0.4]

/**
 * The suspected holes, in time order, each its own. [tracks]: the blurs that are on, as they are now (a blur by hand covers,
 * but never starts or ends a hole). [cuts]: first frames of the shots (the hard cuts only). [aspect]: height / width. [padding]:
 * the area the blur is drawn over, around its box (the look's).
 */
export function holes(tracks: readonly Blur[], cuts: readonly number[], fps: number, aspect: number, padding = 1.6): Hole[] {
  // A box in width units (x and w by the width, y and h scaled by the aspect), so both axes share the unit.
  const box = (t: Pick<Track, 'boxes'>, k: number) => ({ x: t.boxes[k * 4], y: t.boxes[k * 4 + 1] * aspect, w: t.boxes[k * 4 + 2], h: t.boxes[k * 4 + 3] * aspect })
  type B = ReturnType<typeof box>
  const inside = (b: B) => b.x - b.w / 2 >= EDGE && b.x + b.w / 2 <= 1 - EDGE && b.y - b.h / 2 >= EDGE && b.y + b.h / 2 <= aspect - EDGE
  const len = (t: Pick<Track, 'boxes'>) => t.boxes.length / 4
  /**
   * Whether what is drawn on frame [f] covers most of the box [e]: the blurs' own ellipses (as the renderer draws them) and, with
   * [guessed], their guessed boxes' too.
   */
  const covered = (f: number, e: B, guessed: boolean) => {
    const drawn: [number, number, number, number][] = []
    for (const o of tracks) {
      const s = padding * (o.scale ?? 1)
      for (const r of guessed && o.guess ? [o, ...o.guess] : [o]) {
        const k = f - r.first
        if (k < 0 || k >= len(r)) continue
        const d = box(r, k)
        const cy = d.y - 0.06 * d.h, rx = (d.w / 2) * s, ry = (d.h / 2) * s * 1.18
        if (Math.abs(d.x - e.x) < rx + e.w / 2 && Math.abs(cy - e.y) < ry + e.h / 2) drawn.push([d.x, cy, rx, ry])
      }
    }
    let on = 0
    for (const u of POINTS) {
      for (const v of POINTS) {
        const x = e.x + u * e.w, y = e.y + v * e.h
        if (drawn.some(([cx, cy, rx, ry]) => ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1)) on++
      }
    }
    return on >= COVERED * POINTS.length * POINTS.length
  }
  const found: Hole[] = []
  const add = (frame: number, b: B) => {
    const spot = (v: number) => Math.floor(Math.min(1, Math.max(0, v)) * 63.999)
    const key = frame * 4096 + spot(b.x) * 64 + spot(b.y / aspect)
    if (!found.some((h) => h.key === key)) found.push({ frame, x: b.x, y: b.y, size: Math.max(b.w, b.h), key })
  }
  const long = tracks.filter((t) => !t.manual && len(t) >= MIN_TRACK_S * fps)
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
      // Covered on the way for half of the time or more: where the face is expected, by other blurs or guessed boxes.
      let on = 0
      for (let f = end + 1; f < b.first; f++) {
        const u = (f - end) / (gap + 1)
        const at = (p: number, q: number) => p + (q - p) * u
        if (covered(f, { x: at(la.x, fb.x), y: at(la.y, fb.y), w: at(la.w, fb.w), h: at(la.h, fb.h) }, true)) on++
      }
      return on * 2 < gap
    })
    if (back) add(end + 1, la)
  }
  // Long stretches that only guessed boxes cover.
  for (const t of tracks) {
    for (const g of t.guess ?? []) {
      let from = -1
      for (let k = 0; k <= len(g); k++) {
        const f = g.first + k
        const bare = k < len(g) && !covered(f, box(g, k), false)
        if (bare && from < 0) from = f
        if (!bare && from >= 0) {
          if (f - from >= GUESS_S * fps) add(from, box(g, from - g.first))
          from = -1
        }
      }
    }
  }
  return found.sort((a, b) => a.frame - b.frame || a.key - b.key)
}

/**
 * [holes] (in time order) grouped into places: a hole joins a place when it starts almost together with the place's first hole, or
 * soon after it at the same spot. Measured from the first one only, so holes never chain into one place.
 */
function grouped(holes: readonly Hole[], fps: number): Hole[][] {
  const out: Hole[][] = []
  for (const h of holes) {
    const p = out.find(([first]) => {
      const after = h.frame - first.frame
      if (after <= TOGETHER_S * fps) return true
      return after <= MERGE_S * fps && Math.hypot(h.x - first.x, h.y - first.y) < SAME_SPOT * Math.max(h.size, first.size)
    })
    if (p) p.push(h)
    else out.push([h])
  }
  return out
}

/** The places of [holes]: each one's first frame and every hole in it. */
export const places = (holes: readonly Hole[], fps: number): Place[] => grouped(holes, fps).map((p) => ({ frame: p[0].frame, keys: p.map((h) => h.key) }))

/*
 * What has been seen. One "check" goes to the first frame of a place where a hole is not seen yet, and marks only the holes that
 * start on that very frame: a place whose holes start at several frames takes several taps. What one tap marked is one group of
 * keys (closing the notice makes each hole there is a group of its own), and a group lasts while all its holes do: when one of
 * them is fixed, the others are said again.
 */

/**
 * The places with a hole not seen yet, in time order; each with where "check" goes now and the holes it marks there. As many as
 * [places] at most: marking a hole never splits a place.
 */
export function unseen(holes: readonly Hole[], seen: readonly number[][], fps: number): Place[] {
  const known = new Set(seen.flat())
  const out: Place[] = []
  for (const p of grouped(holes, fps)) {
    const open = p.filter((h) => !known.has(h.key))
    if (open.length) out.push({ frame: open[0].frame, keys: open.filter((h) => h.frame === open[0].frame).map((h) => h.key) })
  }
  return out.sort((a, b) => a.frame - b.frame)
}

/** [seen] without the groups of which a hole is no more. */
export function stillThere(seen: readonly number[][], holes: readonly Hole[]): number[][] {
  const there = new Set(holes.map((h) => h.key))
  return seen.filter((g) => g.every((k) => there.has(k)))
}

/** The place to go to next: the first of [open] after the frame [last] (the one gone to before), else the first. */
export const nextPlace = (open: readonly Place[], last: number): Place | undefined => open.find((p) => p.frame > last) ?? open[0]
