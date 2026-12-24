// Extra coverage of the finished detection's tracks, made last, after the sensitivity steps and the tiles. It only ADDS: no box
// of a track is moved, shortened or taken away, and no two tracks are joined into one, so nothing here can blur a face less, or
// make two people one blur (turning one off never turns the other off). As the app's analysis/HoleCover.kt; both read
// shared/vectors/tracker/holes.json.
//  1. A soft cut (the frames changed, their shapes did not: stage lights, a zoom, or a real cut within one set) splits the
//     tracks like any cut. What is found only when it is not a cut ([loose]) is added: a piece the cut made too short to count
//     becomes a blur of its own, and the hold or the fill over the cut becomes guessed boxes.
//  2. A hole: one blur ends and a like one starts near there within a few seconds, in the same shot (soft cuts do not end a
//     shot here), with the way between clear. Both get guessed boxes over it: a slide from one to the other, larger than the
//     face. With several that fit, each of the few most likely gets one.
import type { BoxRun, Det, Track } from './types'
// The values: shared/detect/detect.json (generated).
import {
  TRACK_BRIDGE_DIST as BRIDGE_DIST, TRACK_BRIDGE_DIST_MAX as BRIDGE_DIST_MAX, TRACK_BRIDGE_DIST_PER_S as BRIDGE_PER_S,
  TRACK_BRIDGE_EDGE as EDGE, TRACK_BRIDGE_GAP_COST as GAP_COST, TRACK_BRIDGE_GROW_DIST as GROW_DIST, TRACK_BRIDGE_GROW_MAX as GROW_MAX,
  TRACK_BRIDGE_GROW_PER_S as GROW_PER_S, TRACK_BRIDGE_NEAR as NEAR, TRACK_BRIDGE_RAMP_S as RAMP_S, TRACK_BRIDGE_S as BRIDGE_S, TRACK_BRIDGE_TRIES as TRIES,
  TRACK_EXTEND_S as EXTEND_S, TRACK_SIZE_RATIO as SIZE_RATIO,
} from '../gen/detect.ts'

type Box = [number, number, number, number]

const lastOf = (t: BoxRun) => t.first + t.boxes.length / 4 - 1
const at = (t: BoxRun, i: number): Box | null => {
  const k = i - t.first
  return k < 0 || k * 4 >= t.boxes.length ? null : [t.boxes[k * 4], t.boxes[k * 4 + 1], t.boxes[k * 4 + 2], t.boxes[k * 4 + 3]]
}

function overlap(a: Box, b: Box): number {
  const w = Math.min(a[0] + a[2] / 2, b[0] + b[2] / 2) - Math.max(a[0] - a[2] / 2, b[0] - b[2] / 2)
  const h = Math.min(a[1] + a[3] / 2, b[1] + b[3] / 2) - Math.max(a[1] - a[3] / 2, b[1] - b[3] / 2)
  if (w <= 0 || h <= 0) return 0
  return (w * h) / (a[2] * a[3] + b[2] * b[3] - w * h)
}

/** The same face on a frame: IoU over this. */
const SAME = 0.3

/** The frames [from, to] of [run] as a run of their own. */
const slice = (run: BoxRun, from: number, to: number): BoxRun => ({ first: from, boxes: run.boxes.slice((from - run.first) * 4, (to - run.first + 1) * 4) })

function addGuess(t: Track, run: BoxRun) {
  ;(t.guess ??= []).push(run)
}

/** Step 1: what [loose] (the tracks with the soft cuts taken out) covers that [out] does not. [soft]: the soft cuts' first frames, ascending. */
function rescue(out: Track[], loose: readonly Track[], dets: Map<number, Det[]>, soft: readonly number[]) {
  const base = out.slice()
  let id = base.reduce((m, t) => Math.max(m, t.id), -1) + 1
  for (const l of loose) {
    const end = lastOf(l)
    const bounds = [l.first, ...soft.filter((c) => c > l.first && c <= end), end + 1]
    const parts = bounds.slice(0, -1).map((from, k) => {
      const to = bounds[k + 1] - 1
      const owners = base.filter((t) => {
        for (let i = from; i <= to; i++) {
          const a = at(t, i)
          if (a && overlap(a, at(l, i)!) > SAME) return true
        }
        return false
      })
      let seen = 0
      for (let i = from; i <= to && seen < 2; i++) if (dets.get(i)?.some((d) => overlap([d.cx, d.cy, d.w, d.h], at(l, i)!) > SAME)) seen++
      return { from, to, owners, seen: seen >= 2 }
    })
    parts.forEach((p, k) => {
      // Seen there and no blur of it: the piece the cut made too short, a blur of its own.
      if (p.owners.length === 0 && p.seen) {
        out.push({ id: id++, ...slice(l, p.from, p.to), best: p.from, piece: true })
        return
      }
      const owners = p.owners.length ? p.owners : (parts[k - 1]?.owners.length ? parts[k - 1].owners : parts[k + 1]?.owners ?? [])
      // The frames none of its blurs has.
      for (const o of owners) {
        let from = -1
        for (let i = p.from; i <= p.to + 1; i++) {
          const bare = i <= p.to && !owners.some((x) => at(x, i))
          if (bare && from < 0) from = i
          if (!bare && from >= 0) {
            addGuess(o, slice(l, from, i - 1))
            from = -1
          }
        }
      }
    })
  }
}

/** Step 2. [cuts]: the hard cuts' first frames. [aspect]: height / width. */
function bridge(out: Track[], cuts: readonly number[], fps: number, aspect: number) {
  const gapMax = Math.floor(BRIDGE_S * fps)
  const ext = Math.round(EXTEND_S * fps)
  // Boxes in width units: y and h scaled by the aspect, so both axes share the unit.
  const unit = (b: Box): Box => [b[0], b[1] * aspect, b[2], b[3] * aspect]
  const inside = ([x, y, w, h]: Box) => x - w / 2 >= EDGE && x + w / 2 <= 1 - EDGE && y - h / 2 >= EDGE && y + h / 2 <= aspect - EDGE
  const list = out.filter((t) => !t.manual)
  const found: { a: Track; b: Track; cost: number; grow: number; from: number; to: number; la: Box; fb: Box }[] = []
  for (const a of list) {
    const end = lastOf(a)
    // The last and the first box before the holds: where the face was last seen.
    const from = Math.max(a.first, end - ext)
    const la = unit(at(a, from)!)
    for (const b of list) {
      const gap = b.first - end - 1
      if (b === a || gap < 0 || cuts.some((c) => c > end && c <= b.first)) continue
      const to = Math.min(lastOf(b), b.first + ext)
      // The hole's length is between the two places the face was seen (the holds are not part of it).
      if (to - from > gapMax) continue
      const fb = unit(at(b, to)!)
      const size = Math.max(la[2], la[3])
      const r = fb[2] / la[2]
      if (r <= 1 / SIZE_RATIO || r >= SIZE_RATIO) continue
      const gapS = (to - from) / fps
      const dist = Math.hypot(la[0] - fb[0], la[1] - fb[1])
      if (dist >= size * Math.min(BRIDGE_DIST_MAX, BRIDGE_DIST + BRIDGE_PER_S * gapS)) continue
      if (!inside(la) || !inside(fb)) continue
      const explained = list.some((o) => {
        if (o === a || o === b) return false
        for (let k = end + 1; k < b.first; k++) {
          const box = at(o, k)
          if (!box) continue
          const d = unit(box), f = (k - from) / (to - from)
          if (Math.hypot(d[0] - (la[0] + (fb[0] - la[0]) * f), d[1] - (la[1] + (fb[1] - la[1]) * f)) < size * NEAR) return true
        }
        return false
      })
      if (explained) continue
      const sizes = dist / Math.max(size, 1e-6)
      found.push({ a, b, cost: sizes + GAP_COST * gapS, grow: Math.min(GROW_MAX, GROW_DIST * sizes + GROW_PER_S * gapS), from, to, la, fb })
    }
  }
  // How many cheaper candidates an end (and a start) has: the likely ones are its [TRIES] cheapest, for both.
  const tried = new Map<Track, number>(), starts = new Map<Track, number>()
  for (const x of [...found].sort((u, v) => u.cost - v.cost)) {
    const i = tried.get(x.a) ?? 0, j = starts.get(x.b) ?? 0
    tried.set(x.a, i + 1)
    starts.set(x.b, j + 1)
    if (i >= TRIES || j >= TRIES) continue
    const n = x.to - x.from - 1
    if (n <= 0) continue
    const boxes = new Float32Array(n * 4)
    for (let i = x.from + 1; i < x.to; i++) {
      const f = (i - x.from) / (x.to - x.from)
      const k = 1 + x.grow * Math.min(1, Math.min(i - x.from, x.to - i) / (RAMP_S * fps))
      const v = (c: number) => x.la[c] + (x.fb[c] - x.la[c]) * f
      boxes.set([v(0), v(1) / aspect, v(2) * k, (v(3) * k) / aspect], (i - x.from - 1) * 4)
    }
    // To both: the stretch stays covered while either of the two is on.
    addGuess(x.a, { first: x.from + 1, boxes })
    addGuess(x.b, { first: x.from + 1, boxes: boxes.slice() })
  }
}

/**
 * [tracks] with their extra coverage: the same tracks, unchanged but for [Track.guess], and after them the pieces only [loose]
 * found. [loose]: the tracks made with the [soft] cuts taken out (null when there are none). [cuts]: every cut, soft ones too.
 */
export function coverHoles(tracks: readonly Track[], loose: readonly Track[] | null, dets: Map<number, Det[]>, cuts: readonly number[], soft: readonly number[], fps: number, aspect: number): Track[] {
  const out: Track[] = tracks.map((t) => ({ ...t }))
  const isSoft = new Set(soft)
  if (loose) rescue(out, loose, dets, [...soft].sort((a, b) => a - b))
  bridge(out, cuts.filter((c) => !isSoft.has(c)), fps, aspect)
  return out
}
