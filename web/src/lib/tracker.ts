// Port of the Android app's OfflineTracker (without camera-motion compensation): turns the raw
// per-frame detections into face tracks after the whole video has been seen.
//  1. Hard cuts split shots.
//  2. Detections are linked greedily into tracklets with a constant-velocity prediction.
//  3. A tracklet counts as a face only with enough evidence: several confident detections, or
//     detections confirmed on an upscaled crop. Single-frame clutter rarely gathers that.
//  4. Weak tracklets that directly continue an accepted one are absorbed into it, and tracklets
//     of the same face split by a longer detector dropout are joined.
//  5. Gaps are interpolated, ends held a little longer, and the result is smoothed.
// Coordinates inside are "width units": x and w as a fraction of the width, y and h scaled by
// the aspect ratio so both axes share the unit.
import type { Det, Track } from './types'
// With the extension: tests/fusion.cjs runs it in Node as it is.
import { DEFAULT_THRESHOLDS, type Thresholds } from './sensitivity.ts'
// The values: shared/detect/detect.json, shared with the app's OfflineTracker (generated).
import {
  TRACK_ABSORB_DIST as ABSORB_DIST, TRACK_ABSORB_GAP_S as ABSORB_GAP_S, TRACK_EXTEND_S as EXTEND_S, TRACK_GATE as GATE, TRACK_GATE_PER_S as GATE_PER_S,
  TRACK_LINK_GAP_S as LINK_GAP_S, TRACK_MAX_GAP_S as MAX_GAP_S, TRACK_SHORT_N as SHORT_N, TRACK_SIGMA_POS_S as SIGMA_POS_S, TRACK_SIGMA_SIZE_S as SIGMA_SIZE_S,
  TRACK_SIZE_RATIO as SIZE_RATIO,
} from '../gen/detect.ts'

interface SDet { x: number; y: number; w: number; h: number; score: number; verify: number }

class Tracklet {
  det = new Map<number, SDet>()
  keys: number[] = []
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
  }
  get first() { return this.keys[0] }
  get last() { return this.keys[this.keys.length - 1] }
}

/** A detection under this score is no evidence of a face to the tracker (the detector re-checks only faces from here). */
export const DET_THRESHOLD = DEFAULT_THRESHOLDS.cut
// The other score thresholds (birth 0.45, strong 0.6, verified 0.5, short verified 0.9) are DEFAULT_THRESHOLDS (lib/sensitivity.ts).

/**
 * How many frames behind the newest detection the tracks are still open (lib/partial.ts: what the preview may show of a detection that is still running is older than this).
 * A later detection can still change a frame within it: it links to a tracklet over a gap (MAX_GAP_S), joins two (LINK_GAP_S), absorbs a weak one (ABSORB_GAP_S), and every box is
 * smoothed over its neighbours (a change reaches back 2 sigma again: a neighbour 2 sigma away has 14% of the weight, the cover grows every box by 80% and a size changes by 70% at most between two detections of a track). A track's end held EXTEND_S is inside the link gap. All of it in frames, as the tracker counts them at [fps].
 */
export const openTailFrames = (fps: number): number =>
  Math.floor(Math.max(LINK_GAP_S, MAX_GAP_S, ABSORB_GAP_S) * fps) + 1 + Math.ceil(Math.max(2 * SIGMA_SIZE_S, 2 * SIGMA_POS_S) * fps + 0.5) + 2

/** The tracker's own limits, in frames at [fps] (lib/partial.ts's cover of the frames a later detection can still change reads them). */
export const trackerReach = (fps: number) => ({
  linkFrames: Math.max(Math.floor(LINK_GAP_S * fps), Math.round(MAX_GAP_S * fps), Math.floor(ABSORB_GAP_S * fps)),
  predFrames: Math.floor(0.3 * fps), holdFrames: Math.round(EXTEND_S * fps),
  gate: GATE, gatePerS: GATE_PER_S, sizeRatio: SIZE_RATIO, absorbDist: ABSORB_DIST, mergeDist: 1.5,
})

/**
 * [thr]: the score thresholds, the defaults or lower ones for a sensitivity above 0 (lib/sensitivity.ts).
 */
export function track(n: number, dets: Map<number, Det[]>, cuts: number[], fps: number, aspect: number, sensitive: boolean, thr: Readonly<Thresholds> = DEFAULT_THRESHOLDS): Track[] {
  if (n === 0) return []
  const bounds = [0, ...[...new Set(cuts.filter((c) => c > 0 && c < n))].sort((a, b) => a - b), n]
  const all: Tracklet[] = []
  for (let s = 0; s < bounds.length - 1; s++) all.push(...link(bounds[s], bounds[s + 1], dets, fps, aspect, thr))
  const accepted = merge(all.filter((t) => accept(t, sensitive, thr)), all, fps)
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
