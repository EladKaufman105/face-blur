// Port of the Android app's OfflineTracker (without camera-motion compensation): turns the raw
// per-frame detections into face tracks after the whole video has been seen.
//  1. Hard cuts split shots.
//  2. Detections are linked greedily into tracklets with a constant-velocity prediction.
//  3. A tracklet counts as a face only with enough evidence: several confident detections, or
//     detections confirmed on an upscaled crop. Single-frame clutter rarely gathers that.
//  4. Weak tracklets that directly continue an accepted one are absorbed into it, and tracklets
//     of the same face split by a longer detector dropout are joined.
//  5. Accepted pieces of one face on both sides of a still longer hole are bridged: the face
//     turned, bowed, moved fast or was hidden, and must not show meanwhile.
//  6. Gaps are interpolated (a bridged hole's blur is larger), ends held a little longer, and
//     the result is smoothed.
// Coordinates inside are "width units": x and w as a fraction of the width, y and h scaled by
// the aspect ratio so both axes share the unit.
import type { Det, Track } from './types'
// With the extension: tests/fusion.cjs runs it in Node as it is.
import { DEFAULT_THRESHOLDS, type Thresholds } from './sensitivity.ts'
// The values: shared/detect/detect.json, shared with the app's OfflineTracker (generated).
import {
  TRACK_BRIDGE_AMBIGUITY as AMBIGUITY, TRACK_BRIDGE_DIST as BRIDGE_DIST, TRACK_BRIDGE_DIST_MAX as BRIDGE_DIST_MAX, TRACK_BRIDGE_DIST_PER_S as BRIDGE_PER_S,
  TRACK_BRIDGE_EDGE as EDGE, TRACK_BRIDGE_GAP_COST as GAP_COST, TRACK_BRIDGE_GROW_DIST as GROW_DIST, TRACK_BRIDGE_GROW_MAX as GROW_MAX,
  TRACK_BRIDGE_GROW_PER_S as GROW_PER_S, TRACK_BRIDGE_NEAR as NEAR, TRACK_BRIDGE_RAMP_S as RAMP_S, TRACK_BRIDGE_S as BRIDGE_S,
  TRACK_ABSORB_DIST as ABSORB_DIST, TRACK_ABSORB_GAP_S as ABSORB_GAP_S, TRACK_EXTEND_S as EXTEND_S, TRACK_GATE as GATE, TRACK_GATE_PER_S as GATE_PER_S,
  TRACK_LINK_GAP_S as LINK_GAP_S, TRACK_MAX_GAP_S as MAX_GAP_S, TRACK_SHORT_N as SHORT_N, TRACK_SIGMA_POS_S as SIGMA_POS_S, TRACK_SIGMA_SIZE_S as SIGMA_SIZE_S,
  TRACK_SIZE_RATIO as SIZE_RATIO,
} from '../gen/detect.ts'

interface SDet { x: number; y: number; w: number; h: number; score: number; verify: number }

class Tracklet {
  det = new Map<number, SDet>()
  keys: number[] = []
  /** The holes bridged: the last frame before, the first after, and by how much the blur grows in between. */
  bridges: { from: number; to: number; grow: number }[] = []
  readonly shotStart: number
  readonly shotEnd: number
  // Plain fields (no parameter properties): tests/fusion.cjs runs this file in Node as it is.
  constructor(shotStart: number, shotEnd: number) {
    this.shotStart = shotStart
    this.shotEnd = shotEnd
  }
  add(i: number, d: SDet) {
    if (!this.det.has(i)) this.keys.push(i)
    this.det.set(i, d)
  }
  absorb(o: Tracklet) {
    for (const [k, v] of o.det) this.det.set(k, v)
    this.keys = [...this.det.keys()].sort((a, b) => a - b)
    this.bridges.push(...o.bridges)
  }
  get first() { return this.keys[0] }
  get last() { return this.keys[this.keys.length - 1] }
}

/** A detection under this score is no evidence of a face to the tracker (the detector re-checks only faces from here). */
export const DET_THRESHOLD = DEFAULT_THRESHOLDS.cut
// The other score thresholds (birth 0.45, strong 0.6, verified 0.5, short verified 0.9) are DEFAULT_THRESHOLDS (lib/sensitivity.ts).

/** [thr]: the score thresholds, the defaults or lower ones for a sensitivity above 0 (lib/sensitivity.ts). */
export function track(n: number, dets: Map<number, Det[]>, cuts: number[], fps: number, aspect: number, sensitive: boolean, thr: Readonly<Thresholds> = DEFAULT_THRESHOLDS): Track[] {
  if (n === 0) return []
  const bounds = [0, ...[...new Set(cuts.filter((c) => c > 0 && c < n))].sort((a, b) => a - b), n]
  const all: Tracklet[] = []
  for (let s = 0; s < bounds.length - 1; s++) all.push(...link(bounds[s], bounds[s + 1], dets, fps, aspect, thr))
  const accepted = bridge(merge(all.filter((t) => accept(t, sensitive, thr)), all, fps), fps, aspect)
  return accepted.map((t, id) => {
    const filled = fill(t, fps, aspect)
    const keys = [...filled.keys()].sort((a, b) => a - b)
    const sm = smooth(keys, keys.map((k) => filled.get(k)!), fps)
    let best = t.first, bs = -1
    for (const [k, d] of t.det) if (d.score > bs) { bs = d.score; best = k }
    return { id, first: keys[0], boxes: sm, best }
  })
}

function link(s0: number, s1: number, dets: Map<number, Det[]>, fps: number, aspect: number, thr: Readonly<Thresholds>): Tracklet[] {
  const maxGap = Math.round(MAX_GAP_S * fps)
  const predCap = Math.floor(0.3 * fps)
  const out: Tracklet[] = []
  let active: Tracklet[] = []
  for (let i = s0; i < s1; i++) {
    const raw = dets.get(i)
    if (!raw) continue
    const ds: SDet[] = raw.filter((d) => d.score >= thr.cut).map((d) => ({ x: d.cx, y: d.cy * aspect, w: d.w, h: d.h * aspect, score: d.score, verify: d.verify }))
    active = active.filter((t) => i - t.last <= maxGap)
    const pairs: { cost: number; di: number; t: Tracklet }[] = []
    ds.forEach((d, di) => {
      for (const t of active) {
        const l = t.det.get(t.last)!
        let px = l.x, py = l.y
        if (t.keys.length >= 2) {
          const prevKey = t.keys[t.keys.length - 2]
          const a = t.det.get(prevKey)!
          const dt = t.last - prevKey
          if (dt >= 1 && dt <= maxGap) {
            const g = Math.min(i - t.last, predCap)
            px += (l.x - a.x) / dt * g
            py += (l.y - a.y) / dt * g
          }
        }
        const size = Math.max(l.w, l.h)
        const gap = (i - t.last) / fps
        const dist = Math.hypot(d.x - px, d.y - py)
        const gate = size * (GATE + GATE_PER_S * gap)
        const ratio = Math.max(d.w, l.w) / Math.max(1e-6, Math.min(d.w, l.w))
        if (dist < gate && ratio < SIZE_RATIO) pairs.push({ cost: dist / Math.max(size, 1e-6) + 0.3 * gap, di, t })
      }
    })
    const usedD = new Set<number>()
    const usedT = new Set<Tracklet>()
    for (const p of pairs.sort((a, b) => a.cost - b.cost)) {
      if (usedD.has(p.di) || usedT.has(p.t)) continue
      usedD.add(p.di)
      usedT.add(p.t)
      p.t.add(i, ds[p.di])
    }
    ds.forEach((d, di) => {
      if (usedD.has(di) || d.score < thr.birth) return
      const t = new Tracklet(s0, s1)
      t.add(i, d)
      out.push(t)
      active.push(t)
    })
  }
  return out
}

function accept(t: Tracklet, sensitive: boolean, thr: Readonly<Thresholds>): boolean {
  const v = [...t.det.values()]
  const strong = v.filter((d) => d.score >= thr.strong).length
  const verified = v.filter((d) => d.verify >= thr.verified).length
  if (sensitive) return strong >= 3 || verified >= 1
  if (v.length < SHORT_N) return v.filter((d) => d.verify >= thr.shortVerified).length >= 2
  return strong >= 4 || verified >= 2 || (verified >= 1 && strong >= 2)
}

function merge(list: Tracklet[], all: Tracklet[], fps: number): Tracklet[] {
  const gapMax = Math.floor(LINK_GAP_S * fps)
  list.sort((a, b) => a.first - b.first)
  absorb(list, all, fps)
  let merged = true
  while (merged) {
    merged = false
    outer: for (const a of list) {
      const la = a.det.get(a.last)!
      let best: Tracklet | null = null
      for (const b of list) {
        if (b === a || b.shotStart !== a.shotStart) continue
        const gap = b.first - a.last
        if (gap <= 0 || gap > gapMax) continue
        const fb = b.det.get(b.first)!
        const size = Math.max(la.w, la.h)
        const r = fb.w / la.w
        if (Math.hypot(la.x - fb.x, la.y - fb.y) < 1.5 * size && r > 1 / 1.7 && r < 1.7) {
          if (!best || b.first < best.first) best = b
        }
      }
      if (best) {
        a.absorb(best)
        list.splice(list.indexOf(best), 1)
        merged = true
        break outer
      }
    }
  }
  return list
}

function absorb(accepted: Tracklet[], all: Tracklet[], fps: number) {
  const acc = new Set(accepted)
  const extra = all.filter((t) => !acc.has(t))
  const gapMax = Math.floor(ABSORB_GAP_S * fps)
  let changed = true
  while (changed) {
    changed = false
    loop: for (const a of accepted) {
      for (const b of extra) {
        if (b.shotStart !== a.shotStart) continue
        for (const [x, y] of [[a, b], [b, a]] as const) {
          const g = y.first - x.last
          if (g <= 0 || g > gapMax) continue
          const lx = x.det.get(x.last)!
          const fy = y.det.get(y.first)!
          const size = Math.max(lx.w, lx.h)
          const r = fy.w / lx.w
          if (Math.hypot(lx.x - fy.x, lx.y - fy.y) < ABSORB_DIST * size && r > 1 / 1.5 && r < 1.5) {
            a.absorb(b)
            extra.splice(extra.indexOf(b), 1)
            changed = true
            break loop
          }
        }
      }
    }
  }
}

/** At the frame's edge ([d] in width units): the face may have left through it. */
const atEdge = (d: SDet, aspect: number): boolean => d.x - d.w / 2 < EDGE || d.x + d.w / 2 > 1 - EDGE || d.y - d.h / 2 < EDGE || d.y + d.h / 2 > aspect - EDGE

/**
 * Joins accepted tracklets of one face on both sides of a hole of up to [BRIDGE_S]: in the same shot, close in size and in place
 * (farther the longer the hole), neither end at the frame's edge, no other accepted face on the way between them, and no second
 * candidate nearly as good. Repeats until nothing more joins.
 */
function bridge(list: Tracklet[], fps: number, aspect: number): Tracklet[] {
  const gapMax = Math.floor(BRIDGE_S * fps)
  for (;;) {
    const c: { a: Tracklet; b: Tracklet; cost: number; grow: number }[] = []
    for (const a of list) for (const b of list) {
      if (a === b || a.shotStart !== b.shotStart) continue
      const gap = b.first - a.last
      if (gap <= 0 || gap > gapMax) continue
      const la = a.det.get(a.last)!, fb = b.det.get(b.first)!
      const size = Math.max(la.w, la.h)
      const r = fb.w / la.w
      if (r <= 1 / SIZE_RATIO || r >= SIZE_RATIO) continue
      const gapS = gap / fps
      const dist = Math.hypot(la.x - fb.x, la.y - fb.y)
      if (dist >= size * Math.min(BRIDGE_DIST_MAX, BRIDGE_DIST + BRIDGE_PER_S * gapS)) continue
      if (atEdge(la, aspect) || atEdge(fb, aspect)) continue
      const explained = list.some((o) => o !== a && o !== b && o.keys.some((k) => {
        if (k <= a.last || k >= b.first) return false
        const f = (k - a.last) / gap, d = o.det.get(k)!
        return Math.hypot(d.x - (la.x + (fb.x - la.x) * f), d.y - (la.y + (fb.y - la.y) * f)) < size * NEAR
      }))
      if (explained) continue
      const sizes = dist / Math.max(size, 1e-6)
      c.push({ a, b, cost: sizes + GAP_COST * gapS, grow: Math.min(GROW_MAX, GROW_DIST * sizes + GROW_PER_S * gapS) })
    }
    const used = new Set<Tracklet>()
    for (const x of [...c].sort((u, v) => u.cost - v.cost)) {
      if (used.has(x.a) || used.has(x.b)) continue
      if (c.some((y) => y !== x && (y.a === x.a || y.b === x.b) && y.cost < x.cost + AMBIGUITY)) continue
      used.add(x.a)
      used.add(x.b)
      x.a.bridges.push({ from: x.a.last, to: x.b.first, grow: x.grow })
      x.a.absorb(x.b)
      list.splice(list.indexOf(x.b), 1)
    }
    if (used.size === 0) return list
  }
}

/** Every frame from a little before the first detection to a little after the last, in frame fractions. */
function fill(t: Tracklet, fps: number, aspect: number): Map<number, number[]> {
  const out = new Map<number, number[]>()
  const un = (x: number, y: number, w: number, h: number) => [x, y / aspect, w, h / aspect]
  const keys = t.keys
  for (let k = 0; k < keys.length - 1; k++) {
    const a = keys[k], b = keys[k + 1]
    const da = t.det.get(a)!, db = t.det.get(b)!
    for (let i = a; i < b; i++) {
      const f = (i - a) / (b - a)
      out.set(i, un(da.x + (db.x - da.x) * f, da.y + (db.y - da.y) * f, da.w + (db.w - da.w) * f, da.h + (db.h - da.h) * f))
    }
  }
  // A bridged hole: the face was not seen there, so the blur is larger.
  for (const g of t.bridges) {
    for (let i = g.from + 1; i < g.to; i++) {
      const v = out.get(i)!
      const k = 1 + g.grow * Math.min(1, Math.min(i - g.from, g.to - i) / (RAMP_S * fps))
      out.set(i, [v[0], v[1], v[2] * k, v[3] * k])
    }
  }
  const ext = Math.round(EXTEND_S * fps)
  const d0 = t.det.get(keys[0])!
  const dl = t.det.get(keys[keys.length - 1])!
  out.set(t.last, un(dl.x, dl.y, dl.w, dl.h))
  for (let i = Math.max(t.shotStart, t.first - ext); i < t.first; i++) out.set(i, un(d0.x, d0.y, d0.w, d0.h))
  for (let i = t.last + 1; i < Math.min(t.shotEnd, t.last + ext + 1); i++) out.set(i, un(dl.x, dl.y, dl.w, dl.h))
  return out
}

/** Centered Gaussian over time: position barely (shaky cameras), size more (no breathing). */
function smooth(keys: number[], vals: number[][], fps: number): Float32Array {
  const sig = [SIGMA_POS_S, SIGMA_POS_S, SIGMA_SIZE_S, SIGMA_SIZE_S].map((s) => s * fps)
  const out = new Float32Array(keys.length * 4)
  for (let i = 0; i < keys.length; i++) {
    for (let c = 0; c < 4; c++) {
      const reach = 3 * sig[c] + 0.5
      const s = Math.max(sig[c], 0.5)
      let acc = 0, tw = 0
      for (let j = i; j >= 0 && keys[i] - keys[j] <= reach; j--) {
        const d = (keys[i] - keys[j]) / s
        const wt = Math.exp(-0.5 * d * d)
        acc += vals[j][c] * wt; tw += wt
      }
      for (let j = i + 1; j < keys.length && keys[j] - keys[i] <= reach; j++) {
        const d = (keys[j] - keys[i]) / s
        const wt = Math.exp(-0.5 * d * d)
        acc += vals[j][c] * wt; tw += wt
      }
      out[i * 4 + c] = acc / tw
    }
  }
  return out
}
